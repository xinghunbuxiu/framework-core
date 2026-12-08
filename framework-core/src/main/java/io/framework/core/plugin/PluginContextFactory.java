package io.framework.core.plugin;

import io.framework.api.plugin.PluginContext;

/**
 * Host integration point for constructing the restricted service/configuration
 * view supplied to one trusted plugin during installation or recovery.
 */
@FunctionalInterface
public interface PluginContextFactory {
    PluginContext create(String pluginId);
}
