import com.guicedee.servlets.swaggerui.SwaggerUIRegistration;

open module com.guicedee.swaggerui {
    requires com.guicedee.vertx.web;
    requires static lombok;

    provides com.guicedee.vertx.web.spi.VertxRouterConfigurator with
            SwaggerUIRegistration;
    provides com.guicedee.client.services.config.IGuiceScanModuleExclusions with
            com.guicedee.servlets.swaggerui.SwaggerUIExclusion;
    provides com.guicedee.client.services.config.IGuiceScanJarExclusions with
            com.guicedee.servlets.swaggerui.SwaggerUIExclusion;
}
