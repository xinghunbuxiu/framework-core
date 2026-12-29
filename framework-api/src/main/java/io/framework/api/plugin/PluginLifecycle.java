package io.framework.api.plugin;

/**
 * Plugin-owned contribution tied to its ACTIVE lifecycle. Hooks must be
 * idempotent, scoped to the supplied plugin ID, and reversible after partial failure.
 * Hooks and their implementations are packaged inside the same installed JAR.
 */
public interface PluginLifecycle {
    void registerForOwner(String pluginId);

    void unregisterForOwner(String pluginId);
}
