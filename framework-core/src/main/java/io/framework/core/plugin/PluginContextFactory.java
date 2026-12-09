package io.framework.core.plugin;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;

/**
 * Host integration point for constructing the restricted service/configuration
 * view supplied to one trusted plugin. Manifest requirements describe requested
 * capabilities only; the host must independently enforce deployment grants.
 */
@FunctionalInterface
public interface PluginContextFactory {
    PluginContext create(String pluginId, PluginManifest manifest);
}
