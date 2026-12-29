package io.framework.ai.internal;

import io.framework.api.ai.AiModelAccess;
import io.framework.api.plugin.PluginServiceExport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** ai owns its host service declaration; the kernel only discovers metadata. */
@Configuration(proxyBeanMethods = false)
public class AiModelAccessConfiguration {
    public static final String SERVICE_ID = AiModelAccess.SERVICE_ID;
    public static final String CONTRACT_VERSION = AiModelAccess.CONTRACT_VERSION;

    @Bean
    PluginServiceExport<AiModelAccess> aiHostService(AiModelService implementation) {
        return new PluginServiceExport<>(
                "io.framework.ai",
                SERVICE_ID,
                CONTRACT_VERSION,
                AiModelAccess.class,
                implementation);
    }
}
