package com.guicedee.servlets.swaggerui.tests;

import com.guicedee.client.IGuiceContext;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Owner-level evidence for GuicedEE/GuicedVertxWeb#4 (Swagger UI): A serves the UI at its own route and port with a
 * cache policy, B is started with a different route, no cache header and a different port, C starts with the UI
 * disabled. Nothing configured for an earlier generation may answer in a later one.
 */
public class SwaggerUIResetTest {
    private static final String HOST = "127.0.0.1";
    private static final String[] KEYS = {
        "HTTP_HOST", "HTTP_PORT", "HTTP_ENABLED", "HTTPS_ENABLED", "GUICEDEE_DISCOVERY_MODE",
        "guicedee.swaggerui.enabled", "guicedee.swaggerui.route", "guicedee.swaggerui.cache.enabled",
        "guicedee.swaggerui.cache.maxAgeSeconds", "guicedee.swaggerui.indexPage"
    };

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

    private static HttpResponse<String> get(HttpClient client, int port, String path) throws Exception {
        return client.send(
                HttpRequest.newBuilder(URI.create("http://" + HOST + ":" + port + path))
                        .timeout(Duration.ofSeconds(10))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void assertRefused(int port) throws Exception {
        try (var closed = new Socket()) {
            assertThrows(ConnectException.class, () -> closed.connect(new InetSocketAddress(HOST, port), 3000));
        }
    }

    @Test
    void routeCachePolicyAndEnablementDoNotSurviveDestroy() throws Exception {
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
        int portC;
        do {
            portC = freePort();
        } while (portC == portA || portC == portB);
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            // A serves its index on a route configured with a trailing slash.
            System.setProperty("guicedee.swaggerui.route", "/docs-a/");
            System.setProperty("guicedee.swaggerui.cache.enabled", "true");
            System.setProperty("guicedee.swaggerui.cache.maxAgeSeconds", "invalid");
            start(portA);
            var a = get(client, portA, "/docs-a/");
            assertEquals(200, a.statusCode());
            assertEquals("public, max-age=86400", a.headers().firstValue("cache-control").orElseThrow());
            var explicitIndex = get(client, portA, "/docs-a/index.html");
            assertEquals(200, explicitIndex.statusCode());
            assertEquals(explicitIndex.body(), a.body());
            IGuiceContext.instance().destroy();
            assertRefused(portA);

            // ---- B: /docs-b without caching
            System.setProperty("guicedee.swaggerui.route", "docs-b");
            System.setProperty("guicedee.swaggerui.cache.enabled", "false");
            System.setProperty("guicedee.swaggerui.indexPage", "oauth2-redirect.html");
            start(portB);
            assertRefused(portA);
            var b = get(client, portB, "/docs-b/index.html");
            assertEquals(200, b.statusCode());
            assertTrue(b.headers().firstValue("cache-control").isEmpty(), "A's cache policy survived into B");
            var index = get(client, portB, "/docs-b/");
            var redirect = get(client, portB, "/docs-b/oauth2-redirect.html");
            assertEquals(200, index.statusCode());
            assertEquals(200, redirect.statusCode());
            assertEquals(redirect.body(), index.body());
            assertEquals(404, get(client, portB, "/docs-a/index.html").statusCode(), "A's route answered in B");
            IGuiceContext.instance().destroy();
            assertRefused(portB);

            // ---- C: disabled
            System.setProperty("guicedee.swaggerui.enabled", "false");
            start(portC);
            assertEquals(404, get(client, portC, "/docs-b/index.html").statusCode(), "B's route answered in C");
            assertEquals(404, get(client, portC, "/swagger/index.html").statusCode());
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
