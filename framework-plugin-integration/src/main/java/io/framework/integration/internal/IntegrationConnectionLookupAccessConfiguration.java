package io.framework.integration.internal;

import io.framework.api.integration.IntegrationConnectionLookup;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Integration owns and exports this shared capability from its own plugin container. */
@Configuration(proxyBeanMethods = false)
public class IntegrationConnectionLookupAccessConfiguration {
    public static final String SERVICE_ID = "framework.integration.connection-lookup";
    public static final String CONTRACT_VERSION = "1.0.0";

    @Bean
    PluginServiceExport<IntegrationConnectionLookup> connectionLookupExport(
            IntegrationConnectionLookupService implementation) {
        return new PluginServiceExport<>(
                "io.framework.integration",
                SERVICE_ID,
                CONTRACT_VERSION,
                IntegrationConnectionLookup.class,
                implementation,
                true);
    }
}
