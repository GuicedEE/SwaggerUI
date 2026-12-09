package com.guicedee.servlets.swaggerui.tests;

import com.guicedee.client.IGuiceContext;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Owner-level evidence for GuicedEE/GuicedVertxWeb#4 (Swagger UI, large asset in flight). A client with a tiny receive
 * window starts downloading the largest bundled asset (about 1.9 MB) and stops reading, so the chunked response is
 * parked mid-stream on the server. {@code destroy()} must complete, the parked connection must be closed rather than
 * left open (and must not have been completed), the port must be released, and generation B must serve the whole asset.
 */
public class SwaggerUIInFlightAssetTest {
    private static final String HOST = "127.0.0.1";
    private static final String ASSET = "/swagger/swagger-ui-bundle.js.map";
    private static final String[] KEYS = {"HTTP_HOST", "HTTP_PORT", "HTTP_ENABLED", "HTTPS_ENABLED", "GUICEDEE_DISCOVERY_MODE"};

    private static int freePort() throws Exception {
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName(HOST))) {
            return socket.getLocalPort();
        }
    }

    private static void start(int port) throws Exception {
        System.setProperty("HTTP_PORT", Integer.toString(port));
        IGuiceContext.registerModule("guiced.swagger.ui.tests");
        var context = IGuiceContext.instance();
        context.inject();
        context.getLoadingFinished().toCompletionStage().toCompletableFuture().get(15, TimeUnit.SECONDS);
    }

    private static void assertRefused(int port) throws Exception {
        try (var closed = new Socket()) {
            assertThrows(ConnectException.class, () -> closed.connect(new InetSocketAddress(HOST, port), 3000));
        }
    }

    @Test
    void largeAssetInFlightIsClosedByDestroyAndServedWholeByTheNextGeneration() throws Exception {
        Map<String, String> previous = new HashMap<>();
        for (String key : KEYS) previous.put(key, System.getProperty(key));
        System.setProperty("GUICEDEE_DISCOVERY_MODE", "spi");
        System.setProperty("HTTP_HOST", HOST);
        System.setProperty("HTTP_ENABLED", "true");
        System.setProperty("HTTPS_ENABLED", "false");
        int portA = freePort();
        int portB;
        do {
            portB = freePort();
        } while (portB == portA);
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            // ---- A: park the download mid-stream
            start(portA);
            long received;
            boolean cleanEnd;
            try (var parked = new Socket()) {
                parked.setReceiveBufferSize(1024); // before connect, so the advertised window stays small
                parked.connect(new InetSocketAddress(HOST, portA), 3000);
                parked.setSoTimeout(10_000);
                parked.getOutputStream()
                        .write(("GET " + ASSET + " HTTP/1.1\r\nHost: " + HOST + "\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                var input = parked.getInputStream();
                var head = new ByteArrayOutputStream();
                var buffer = new byte[512];
                int read = input.read(buffer); // the response has started
                assertTrue(read > 0, "no response bytes before destroy");
                head.write(buffer, 0, read);
                assertTrue(
                        head.toString(StandardCharsets.US_ASCII).startsWith("HTTP/1.1 200"),
                        head.toString(StandardCharsets.US_ASCII));
                Thread.sleep(500); // let the server fill the pipe and block on the unread socket
                long before = head.size();

                long begin = System.nanoTime();
                IGuiceContext.instance().destroy(); // the stream is still pending
                long destroyMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
                assertTrue(destroyMillis < 15_000, "destroy waited on the parked download: " + destroyMillis + "ms");

                received = before;
                cleanEnd = false;
                var tail = new ByteArrayOutputStream();
                try {
                    int n;
                    while ((n = input.read(buffer)) != -1) {
                        received += n;
                        tail.write(buffer, 0, n);
                    }
                } catch (SocketTimeoutException stillOpen) {
                    fail("the parked connection was left open after destroy, received " + received + " bytes");
                } catch (IOException reset) {
                    // an abortive close is a close
                }
                // a completed chunked body ends with the zero-length chunk
                var end = tail.toString(StandardCharsets.ISO_8859_1);
                cleanEnd = end.endsWith("0\r\n\r\n");
            }
            assertFalse(cleanEnd, "the parked asset was completed instead of being closed");
            assertRefused(portA);

            // ---- B: the same asset, in full
            start(portB);
            var full = client.send(
                    HttpRequest.newBuilder(URI.create("http://" + HOST + ":" + portB + ASSET))
                            .timeout(Duration.ofSeconds(20))
                            .build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, full.statusCode());
            assertTrue(full.body().length > 1_000_000, "asset size " + full.body().length);
            assertTrue(
                    received < full.body().length,
                    "A delivered the whole asset (" + received + " of " + full.body().length + ") despite the parked client");
        } finally {
            try {
                IGuiceContext.instance().destroy();
            } finally {
                previous.forEach((key, value) -> {
                    if (value == null) System.clearProperty(key);
                    else System.setProperty(key, value);
                });
            }
        }
    }
}
