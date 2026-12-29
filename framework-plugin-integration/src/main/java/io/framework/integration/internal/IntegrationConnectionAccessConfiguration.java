package io.framework.integration.internal;

import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** integration owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class IntegrationConnectionAccessConfiguration {
    public static final String SERVICE_ID = IntegrationConnectionAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = IntegrationConnectionAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<IntegrationConnectionAccess> integrationHostService(
            IntegrationConnectionService implementation) {
        return new PluginServiceExport<>(
                "io.framework.integration",
                SERVICE_ID,
                CONTRACT_VERSION,
                IntegrationConnectionAccess.class,
                implementation);
    }
}
