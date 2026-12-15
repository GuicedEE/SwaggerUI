package com.guicedee.servlets.swaggerui.tests;

import com.guicedee.client.services.config.IGuiceScanJarExclusions;
import com.guicedee.client.services.config.IGuiceScanModuleExclusions;
import com.guicedee.vertx.web.spi.VertxRouterConfigurator;
import org.junit.jupiter.api.Test;

import java.util.ServiceLoader;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SwaggerUIServicesTest {
    private static final String SWAGGER_MODULE = "com.guicedee.swaggerui";

    @Test
    void publishesLateRouterConfiguration() {
        var registration = swaggerService(VertxRouterConfigurator.class);
        assertEquals(Integer.MAX_VALUE - 100, registration.sortOrder());
    }

    @Test
    void excludesItsModuleAndVersionedOrUnversionedJarsFromScanning() {
        var moduleExclusions = swaggerService(IGuiceScanModuleExclusions.class);
        var jarExclusions = swaggerService(IGuiceScanJarExclusions.class);

        assertEquals(Set.of(SWAGGER_MODULE), moduleExclusions.excludeModules());
        assertEquals(Set.of("swagger-ui.jar", "swagger-ui-0*.jar", "swagger-ui-1*.jar", "swagger-ui-2*.jar",
                "swagger-ui-3*.jar", "swagger-ui-4*.jar", "swagger-ui-5*.jar", "swagger-ui-6*.jar",
                "swagger-ui-7*.jar", "swagger-ui-8*.jar", "swagger-ui-9*.jar"), jarExclusions.excludeJars());
    }

    private static <T> T swaggerService(Class<T> service) {
        return ServiceLoader.load(service).stream()
                .filter(provider -> SWAGGER_MODULE.equals(provider.type().getModule().getName()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing Swagger UI provider for " + service.getSimpleName()))
                .get();
    }
}
