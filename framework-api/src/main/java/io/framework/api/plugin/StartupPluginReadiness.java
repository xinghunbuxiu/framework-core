package io.framework.api.plugin;

/** Required constructor dependency for startup plugin configurations that use persistent state. */
public interface StartupPluginReadiness {
    void requireInitialized(String pluginId);
}
