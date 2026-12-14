package io.framework.core.node;

/** Stable status codes persisted on fw_node_type. */
public enum NodeTypeStatus {
    ACTIVE,
    RETIRED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
