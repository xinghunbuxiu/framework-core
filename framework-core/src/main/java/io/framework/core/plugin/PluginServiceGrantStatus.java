package io.framework.core.plugin;

/** Stable status codes persisted on fw_plugin_service_grant. */
public enum PluginServiceGrantStatus {
    GRANTED,
    REVOKED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
