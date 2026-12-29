package io.framework.integration.internal;

import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Integration owns and exports this shared capability from its own plugin container. */
@Configuration(proxyBeanMethods = false)
public class IntegrationConnectorCatalogAccessConfiguration {
    public static final String SERVICE_ID = "framework.integration.connector-catalog";
    public static final String CONTRACT_VERSION = "1.0.0";

    @Bean
    PluginServiceExport<IntegrationConnectorCatalogAccess> connectorCatalogExport(
            IntegrationConnectorCatalogService implementation) {
        return new PluginServiceExport<>(
                "io.framework.integration",
                SERVICE_ID,
                CONTRACT_VERSION,
                IntegrationConnectorCatalogAccess.class,
                implementation,
                true);
    }
}
