package io.framework.api.plugin;

import java.util.Map;

/**
 * Restricted services and configuration exposed by the Framework to a trusted plugin.
 * Service contracts must be public interfaces from framework-api. A service ID is
 * a stable capability identifier, not a Java implementation class name.
 */
public interface PluginContext {
    <T> T service(String serviceId, Class<T> serviceContract);
    Map<String, String> configuration();
}
