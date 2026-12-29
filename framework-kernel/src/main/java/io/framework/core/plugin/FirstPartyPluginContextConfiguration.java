package io.framework.core.plugin;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * Default host context for trusted first-party plugins.
 * Supplies configuration only; declared services resolve through
 * {@link ManifestBoundPluginContext} + durable grants.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "framework.plugin", name = "enabled", havingValue = "true")
public class FirstPartyPluginContextConfiguration {

    @Bean
    @ConditionalOnMissingBean(PluginContextFactory.class)
    PluginContextFactory firstPartyPluginContextFactory() {
        return (pluginId, manifest) -> {
            if (pluginId == null || pluginId.isBlank())
                throw new IllegalArgumentException("pluginId is required");
            if (manifest == null)
                throw new IllegalArgumentException("Plugin manifest is required");
            return new PluginContext() {
                @Override
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    throw new IllegalStateException(
                        "Plugin services resolve through ManifestBoundPluginContext, not the host factory");
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
        };
    }
}
