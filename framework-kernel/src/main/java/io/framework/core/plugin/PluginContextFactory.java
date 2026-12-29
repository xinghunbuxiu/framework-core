package io.framework.core.plugin;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;

/**
 * Host integration point for constructing plugin-specific configuration.
 * Core wraps the returned context and owns all service resolution through
 * PluginServiceAccessService; implementations must not use service() to bypass
 * the Framework service registry or durable plugin grants.
 */
@FunctionalInterface
public interface PluginContextFactory {
    PluginContext create(String pluginId, PluginManifest manifest);
}
