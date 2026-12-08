package io.framework.api.plugin;

import java.util.Map;

/**
 * Restricted services and configuration exposed by the Framework to a trusted plugin.
 * Service contracts must be public interfaces from framework-api.
 */
public interface PluginContext {
    <T> T service(Class<T> serviceContract);
    Map<String, String> configuration();
}
