package io.framework.core.auth.authorization;

/** Stable status codes persisted on fw_node_relation for authorization checks. */
public enum AuthorizationRelationStatus {
    ACTIVE,
    SUSPENDED,
    REVOKED,
    EXPIRED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
