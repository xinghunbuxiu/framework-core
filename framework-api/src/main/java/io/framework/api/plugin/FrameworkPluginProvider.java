package io.framework.api.plugin;

import java.util.Collection;

/**
 * ServiceLoader entry point implemented by a trusted Framework plugin.
 */
public interface FrameworkPluginProvider {
    String pluginId();
    Collection<NodeContribution> contribute(PluginContext context);
    default void start(PluginContext context) {}
    default void stop() {}
}
