package io.framework.core.plugin;

import io.framework.api.plugin.PluginRuntimeAccess;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Supplies generic runtime state without exposing kernel implementation types to plugins. */
@Component
public final class PluginRuntimeAccessAdapter implements PluginRuntimeAccess {
    private final PluginServiceRegistry registry;
    private final PluginServiceLifecycle lifecycle;

    public PluginRuntimeAccessAdapter(
            PluginServiceRegistry registry, PluginServiceLifecycle lifecycle) {
        this.registry = registry;
        this.lifecycle = lifecycle;
    }

    @Override
    public boolean isRegisteredForOwner(String pluginId) {
        return lifecycle.isRegisteredForOwner(pluginId);
    }

    @Override
    public <T> Optional<T> resolve(String serviceId, String version, Class<T> contract) {
        return registry.resolve(serviceId, version, contract);
    }
}
