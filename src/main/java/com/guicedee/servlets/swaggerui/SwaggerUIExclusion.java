package com.guicedee.servlets.swaggerui;

import com.guicedee.client.services.config.IGuiceScanModuleExclusions;
import com.guicedee.client.services.config.IGuiceScanJarExclusions;
import java.util.LinkedHashSet;
import java.util.Set;

/** SPI services and direct resource access do not require scanning this library. */
public class SwaggerUIExclusion
        implements IGuiceScanModuleExclusions<SwaggerUIExclusion>, IGuiceScanJarExclusions<SwaggerUIExclusion> {
    @Override
    public Set<String> excludeModules() {
        return Set.of("com.guicedee.swaggerui");
    }

    @Override
    public Set<String> excludeJars() {
        Set<String> jars = new LinkedHashSet<>();
        jars.add("swagger-ui.jar");
        for (int digit = 0; digit <= 9; digit++) jars.add("swagger-ui-" + digit + "*.jar");
        return jars;
    }
}
