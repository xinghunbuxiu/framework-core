package io.framework.api.plugin;

import java.util.Collection;

/** ServiceLoader entry point implemented by a trusted Framework plugin. */
public interface FrameworkPluginProvider {
    String pluginId();

    /** Plugin-owned runtime configuration classes, packaged in the same plugin JAR. */
    default Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of();
    }

    Collection<NodeContribution> contribute(PluginContext context);

    default void start(PluginContext context) {}

    default void stop() {}
}
