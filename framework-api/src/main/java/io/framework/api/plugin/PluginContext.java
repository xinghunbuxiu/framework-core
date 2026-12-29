package io.framework.api.plugin;

import java.util.Map;

/**
 * Restricted services and configuration exposed by the Framework to a trusted plugin. Service
 * contracts are public platform or plugin-owned interfaces. A service ID is a stable capability
 * identifier, not a Java implementation class name. Resolved references remain subject to runtime
 * revocation; caching a reference does not permit new calls after its exporting plugin starts
 * service withdrawal.
 */
public interface PluginContext {
    <T> T service(String serviceId, Class<T> serviceContract);

    Map<String, String> configuration();
}
