package io.framework.core.node;

/** Stable status codes persisted on fw_node_relation (Flyway CHECK). */
public enum NodeRelationStatus {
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

    /** Live (non-terminal) statuses that participate in uniqueness / cardinality / expiry. */
    public static String[] liveCodes() {
        return new String[] { ACTIVE.code(), SUSPENDED.code() };
    }

    public boolean isLive() {
        return this == ACTIVE || this == SUSPENDED;
    }

    public boolean isTerminal() {
        return this == REVOKED || this == EXPIRED;
    }

    public static boolean isKnown(String raw) {
        if (raw == null || raw.isBlank()) return false;
        for (NodeRelationStatus status : values()) {
            if (status.matches(raw)) return true;
        }
        return false;
    }
}
