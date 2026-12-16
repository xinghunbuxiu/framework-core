package io.framework.core.plugin;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * Default host context for trusted first-party plugins that declare no Framework services.
 * Deployments that need service wiring must supply their own {@link PluginContextFactory}.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "framework.plugin", name = "enabled", havingValue = "true")
public class FirstPartyPluginContextConfiguration {

    @Bean
    @ConditionalOnMissingBean(PluginContextFactory.class)
    PluginContextFactory serviceFreeFirstPartyPluginContextFactory() {
        return (pluginId, manifest) -> {
            if (pluginId == null || pluginId.isBlank())
                throw new IllegalArgumentException("pluginId is required");
            if (manifest == null)
                throw new IllegalArgumentException("Plugin manifest is required");
            if (!manifest.requiredServices().isEmpty()) {
                throw new IllegalStateException(
                    "Default PluginContextFactory only supports first-party plugins with no required services: "
                        + pluginId);
            }
            return new PluginContext() {
                @Override
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    throw new IllegalStateException(
                        "Plugin " + pluginId + " declared no required services");
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
        };
    }
}
