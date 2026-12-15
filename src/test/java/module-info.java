module guiced.swagger.ui.tests {
    requires com.guicedee.swaggerui;
    requires com.guicedee.client;
    requires com.guicedee.guicedinjection;
    requires com.guicedee.vertx.web;
    requires org.junit.jupiter.api;
    requires java.net.http;

    uses com.guicedee.client.services.config.IGuiceScanJarExclusions;
    uses com.guicedee.client.services.config.IGuiceScanModuleExclusions;
    uses com.guicedee.vertx.web.spi.VertxRouterConfigurator;

    opens com.guicedee.servlets.swaggerui.tests to
            com.google.guice,
            tools.jackson.databind,
            org.junit.platform.commons;
}
