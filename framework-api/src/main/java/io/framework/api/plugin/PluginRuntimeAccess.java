package io.framework.api.plugin;

import java.util.Optional;

/** Generic process-local collaboration for trusted first-party plugin runtimes. */
public interface PluginRuntimeAccess {
    boolean isRegisteredForOwner(String pluginId);

    <T> Optional<T> resolve(String serviceId, String contractVersion, Class<T> serviceContract);
}
