package io.framework.core.plugin;

/** Stable status codes persisted on fw_plugin_node_binding. */
public enum PluginBindingStatus {
    BOUND,
    RELEASED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
