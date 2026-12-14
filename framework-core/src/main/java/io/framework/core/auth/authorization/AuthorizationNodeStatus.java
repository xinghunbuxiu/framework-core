package io.framework.core.auth.authorization;

/** Stable status codes persisted on fw_node for authorization checks. */
public enum AuthorizationNodeStatus {
    PENDING,
    ACTIVE,
    SUSPENDED,
    DISABLED,
    TOMBSTONED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
