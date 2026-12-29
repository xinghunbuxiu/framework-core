package io.framework.api.plugin;

/** Published only in the owning plugin container after its Gate actions become ACTIVE. */
public record PluginActivatedEvent(String pluginId) {}
