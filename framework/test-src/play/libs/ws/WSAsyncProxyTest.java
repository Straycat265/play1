package play.libs.ws;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import play.PlayBuilder;
import play.libs.WS.HttpResponse;

/**
 * Tests for the proxy settings of {@link WSAsync}.
 */
public class WSAsyncProxyTest {

    @Test
    public void proxyUserAndPasswordAreSentAsBasicCredentials() throws Exception {
        try (ServerSocket proxy = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> proxyAuthorization = new CompletableFuture<>();
            Thread proxyThread = new Thread(() -> challengeThenAnswer(proxy, proxyAuthorization));
            proxyThread.setDaemon(true);
            proxyThread.start();

            Properties configuration = new Properties();
            configuration.setProperty("http.proxyHost", "127.0.0.1");
            configuration.setProperty("http.proxyPort", String.valueOf(proxy.getLocalPort()));
            configuration.setProperty("http.proxyUser", "bob");
            configuration.setProperty("http.proxyPassword", "secret");
            new PlayBuilder().withConfiguration(configuration).build();

            WSAsync ws = new WSAsync();
            try {
                HttpResponse response = ws.newRequest("http://example.test/hello", "utf-8").get();

                assertEquals(200, response.getStatus().intValue());
                String expected = "Basic " + Base64.getEncoder().encodeToString("bob:secret".getBytes(StandardCharsets.UTF_8));
                assertEquals(expected, proxyAuthorization.get(5, TimeUnit.SECONDS));
            } finally {
                ws.stop();
            }
        }
    }

    /**
     * Acts as a proxy that requires Basic credentials: answers 407 to a request without a
     * Proxy-Authorization header, and 200 to the first request that has one, recording its value.
     */
    private static void challengeThenAnswer(ServerSocket proxy, CompletableFuture<String> proxyAuthorization) {
        try {
            while (!proxyAuthorization.isDone()) {
                try (Socket socket = proxy.accept()) {
                    BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
                    String header = null;
                    String line;
                    while ((line = in.readLine()) != null && !line.isEmpty()) {
                        if (line.toLowerCase().startsWith("proxy-authorization:")) {
                            header = line.substring(line.indexOf(':') + 1).trim();
                        }
                    }
                    String response = header == null
                            ? "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"test\"\r\n"
                                    + "Content-Length: 0\r\nConnection: close\r\n\r\n"
                            : "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok";
                    socket.getOutputStream().write(response.getBytes(StandardCharsets.ISO_8859_1));
                    socket.getOutputStream().flush();
                    if (header != null) {
                        proxyAuthorization.complete(header);
                    }
                }
            }
        } catch (Exception e) {
            proxyAuthorization.completeExceptionally(e);
        }
    }
}
