package com.guicedee.servlets.swaggerui.tests;

import com.guicedee.client.IGuiceContext;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

public class SwaggerUITest {
    private static final String SWAGGER_URL = "http://localhost:8080/swagger/";
    private static final String ROUTE_PROPERTY = "guicedee.swaggerui.route";
    private static final String CACHE_MAX_AGE_PROPERTY = "guicedee.swaggerui.cache.maxAgeSeconds";

    @Test
    public void testSwagger() throws Exception {
        String previousRoute = System.setProperty(ROUTE_PROPERTY, "   ");
        String previousMaxAge = System.setProperty(CACHE_MAX_AGE_PROPERTY, " 0 ");
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            IGuiceContext.registerModule("guiced.swagger.ui.tests");
            var context = IGuiceContext.instance();
            context.inject();
            context.getLoadingFinished().toCompletionStage().toCompletableFuture().get(15, TimeUnit.SECONDS);

            Module assets = ModuleLayer.boot().findModule("com.guicedee.swaggerui").orElseThrow();
            assertAsset(client, assets, "", "index.html");
            assertEquals("public, max-age=0", client.send(request("index.html"),
                    HttpResponse.BodyHandlers.discarding()).headers().firstValue("cache-control").orElseThrow());

            // Exercise multi-chunk assets and verify every byte, including the final short chunk.
            for (String file : new String[] {"index.html", "swagger-ui-bundle.js", "swagger-ui.css", "favicon-16x16.png"}) {
                assertAsset(client, assets, file, file);
            }
            assertEquals(404, client.send(request("absent.js"), HttpResponse.BodyHandlers.discarding()).statusCode());
        } finally {
            try {
                IGuiceContext.instance().destroy();
            } finally {
                if (previousRoute == null) {
                    System.clearProperty(ROUTE_PROPERTY);
                } else {
                    System.setProperty(ROUTE_PROPERTY, previousRoute);
                }
                if (previousMaxAge == null) {
                    System.clearProperty(CACHE_MAX_AGE_PROPERTY);
                } else {
                    System.setProperty(CACHE_MAX_AGE_PROPERTY, previousMaxAge);
                }
            }
        }
    }

    private static void assertAsset(HttpClient client, Module assets, String path, String file) throws Exception {
        var asset = client.send(request(path), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, asset.statusCode(), path);
        try (var expected = assets.getResourceAsStream("swagger/" + file)) {
            assertNotNull(expected, file);
            assertArrayEquals(expected.readAllBytes(), asset.body(), file);
        }
    }

    private static HttpRequest request(String path) {
        return HttpRequest.newBuilder(URI.create(SWAGGER_URL + path)).timeout(Duration.ofSeconds(10)).build();
    }

    public static void main(String[] args) {
        IGuiceContext.instance().inject();
    }
}
