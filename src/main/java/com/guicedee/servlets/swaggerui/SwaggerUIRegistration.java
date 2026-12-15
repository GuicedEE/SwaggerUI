package com.guicedee.servlets.swaggerui;

import com.google.common.base.Strings;
import com.guicedee.vertx.web.spi.VertxRouterConfigurator;
import io.vertx.core.Future;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.http.MimeMapping;
import io.vertx.ext.web.Router;
import io.vertx.ext.web.RoutingContext;
import lombok.extern.log4j.Log4j2;

import java.io.InputStream;

/**
 * Registers the Swagger UI static content with a Vert.x {@link Router}.
 * <p>
 * The handler serves resources from the {@code swagger} classpath directory
 * under the {@code /swagger/*} path by default. Configuration is driven by
 * system properties (with optional environment variable fallbacks) so the
 * endpoint can be made production ready without code changes.
 * </p>
 * <p>
 * Supported configuration keys:
 * </p>
 * <ul>
 *     <li>{@value #PROPERTY_ENABLED} (default {@value #DEFAULT_ENABLED})</li>
 *     <li>{@value #PROPERTY_ROUTE} (default {@value #DEFAULT_ROUTE})</li>
 *     <li>{@value #PROPERTY_RESOURCE_ROOT} (default {@value #DEFAULT_RESOURCE_ROOT})</li>
 *     <li>{@value #PROPERTY_FILES_READ_ONLY} (default {@value #DEFAULT_FILES_READ_ONLY})</li>
 *     <li>{@value #PROPERTY_CACHE_ENABLED} (default {@value #DEFAULT_CACHE_ENABLED})</li>
 *     <li>{@value #PROPERTY_CACHE_MAX_AGE_SECONDS} (default {@value #DEFAULT_CACHE_MAX_AGE_SECONDS})</li>
 *     <li>{@value #PROPERTY_DIRECTORY_LISTING} (default {@value #DEFAULT_DIRECTORY_LISTING})</li>
 *     <li>{@value #PROPERTY_INDEX_PAGE} (default {@value #DEFAULT_INDEX_PAGE})</li>
 * </ul>
 */
@Log4j2
public class SwaggerUIRegistration implements VertxRouterConfigurator<SwaggerUIRegistration> {
    @Override
    public Integer sortOrder() {
        return Integer.MAX_VALUE - 100;
    }

    public static final String PROPERTY_ENABLED = "guicedee.swaggerui.enabled";
    public static final String PROPERTY_ROUTE = "guicedee.swaggerui.route";
    public static final String PROPERTY_RESOURCE_ROOT = "guicedee.swaggerui.resourceRoot";
    public static final String PROPERTY_FILES_READ_ONLY = "guicedee.swaggerui.filesReadOnly";
    public static final String PROPERTY_CACHE_ENABLED = "guicedee.swaggerui.cache.enabled";
    public static final String PROPERTY_CACHE_MAX_AGE_SECONDS = "guicedee.swaggerui.cache.maxAgeSeconds";
    public static final String PROPERTY_DIRECTORY_LISTING = "guicedee.swaggerui.directoryListing";
    public static final String PROPERTY_INDEX_PAGE = "guicedee.swaggerui.indexPage";

    public static final boolean DEFAULT_ENABLED = true;
    public static final String DEFAULT_ROUTE = "/swagger/*";
    public static final String DEFAULT_RESOURCE_ROOT = "swagger";
    public static final boolean DEFAULT_FILES_READ_ONLY = true;
    public static final boolean DEFAULT_CACHE_ENABLED = true;
    public static final long DEFAULT_CACHE_MAX_AGE_SECONDS = 86400L;
    public static final boolean DEFAULT_DIRECTORY_LISTING = false;
    public static final String DEFAULT_INDEX_PAGE = "index.html";

    // HTTP and JPMS resource names both use a forward slash on every platform.
    private static final String PATH_SEPARATOR = "/";
    private static final String ROUTE_WILDCARD = PATH_SEPARATOR + "*";
    private static final Module SWAGGER_MODULE = SwaggerUIRegistration.class.getModule();

    /**
     * Adds the Swagger UI static handler to the supplied router.
     * <p>
     * Uses direct classpath resource loading via {@link Module#getResourceAsStream(String)}
     * to serve files, which is compatible with JPMS where the Vert.x
     * static handler file resolver cannot access module resources.
     * </p>
     *
     * @param router the router to configure
     * @return the same router instance after registration
     */
    @Override
    public Router builder(Router router) {
        if (!readBoolean(PROPERTY_ENABLED, DEFAULT_ENABLED)) {
            return router;
        }
        String configuredRoute = readString(PROPERTY_ROUTE, DEFAULT_ROUTE);
        String routePath = normalizeRoutePath(configuredRoute);
        String prefix = routePath.endsWith("*") ? routePath.substring(0, routePath.length() - 1) : routePath;
        String route = wildcardRoute(routePath);
        String resourceRoot = readString(PROPERTY_RESOURCE_ROOT, DEFAULT_RESOURCE_ROOT);
        String indexPage = readString(PROPERTY_INDEX_PAGE, DEFAULT_INDEX_PAGE);
        long maxAge = readLong(PROPERTY_CACHE_MAX_AGE_SECONDS, DEFAULT_CACHE_MAX_AGE_SECONDS);
        String cacheControl = readBoolean(PROPERTY_CACHE_ENABLED, DEFAULT_CACHE_ENABLED)
                ? "public, max-age=" + maxAge : null;

        log.info("Registering Swagger UI route {} from resource root {}", route, resourceRoot);
        router.get(route).handler(context -> {
            String path = assetPath(context.normalizedPath(), prefix, indexPage);
            serveAsset(context, resourceRoot + PATH_SEPARATOR + path, MimeMapping.mimeTypeForFilename(path),
                    cacheControl);
        });
        return router;
    }

    private static String assetPath(String requestPath, String prefix, String indexPage) {
        String path = requestPath.length() > prefix.length() ? requestPath.substring(prefix.length()) : "";
        if (path.startsWith(PATH_SEPARATOR)) {
            path = path.substring(PATH_SEPARATOR.length());
        }
        return path.isEmpty() ? indexPage : path;
    }

    private static void serveAsset(RoutingContext context, String resource, String contentType, String cacheControl) {
        log.trace("Serving Swagger UI resource {}", resource);
        context.vertx()
                .executeBlocking(() -> SWAGGER_MODULE.getResourceAsStream(resource))
                .compose(input -> {
                    if (input == null) {
                        return context.response().setStatusCode(404).end();
                    }
                    var response = context.response().setChunked(true).putHeader("content-type", contentType);
                    if (cacheControl != null) {
                        response.putHeader("cache-control", cacheControl);
                    }
                    return writeChunks(context, input)
                            .eventually(() -> context.vertx().executeBlocking(() -> {
                                input.close();
                                return null;
                            }));
                })
                .onFailure(failure -> {
                    // Client disconnects and server shutdown can close an in-flight response.
                    if (!context.response().closed()) {
                        context.fail(failure);
                    }
                });
    }

    private static Future<Void> writeChunks(RoutingContext context, InputStream input) {
        // Classpath resources may be compressed JAR entries. Read on a worker, then wait
        // for each asynchronous write before reading more, bounding transient asset buffers.
        return context.vertx()
                .executeBlocking(() -> input.readNBytes(32 * 1024))
                .compose(bytes -> bytes.length == 0
                        ? context.response().end()
                        : context.response()
                                .write(Buffer.buffer(bytes))
                                .compose(ignored -> writeChunks(context, input)));
    }

    private static String normalizeRoutePath(String route) {
        if (route.isEmpty()) {
            return DEFAULT_ROUTE;
        }
        return route.startsWith(PATH_SEPARATOR) ? route : PATH_SEPARATOR + route;
    }

    private static String wildcardRoute(String route) {
        if (route.endsWith(PATH_SEPARATOR)) {
            return route + "*";
        }
        if (route.endsWith(ROUTE_WILDCARD)) {
            return route;
        }
        return route + ROUTE_WILDCARD;
    }

    private static String readString(String key, String defaultValue) {
        String value = getConfigValue(key);
        return Strings.isNullOrEmpty(value) ? defaultValue : value.trim();
    }

    private static boolean readBoolean(String key, boolean defaultValue) {
        String value = getConfigValue(key);
        return Strings.isNullOrEmpty(value) ? defaultValue : Boolean.parseBoolean(value.trim());
    }

    private static long readLong(String key, long defaultValue) {
        String value = getConfigValue(key);
        if (Strings.isNullOrEmpty(value)) {
            return defaultValue;
        }
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException ignored) {
            return defaultValue;
        }
    }

    private static String getConfigValue(String key) {
        return com.guicedee.client.Environment.getSystemPropertyOrEnvironment(key, null);
    }
}
