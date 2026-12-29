package io.framework.core.node;

/** Stable status codes persisted on fw_node. */
public enum NodeStatus {
    PENDING,
    ACTIVE,
    SUSPENDED,
    DISABLED,
    ARCHIVED,
    TOMBSTONED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }

    /** Statuses that block archival of an ancestor (live dependents that are not yet archived). */
    public static String[] archivableDependentCodes() {
        return new String[] {
            PENDING.code(), ACTIVE.code(), SUSPENDED.code(), DISABLED.code()
        };
    }

    /** Statuses from which a Node may transition into ARCHIVED. */
    public static String[] archivableSourceCodes() {
        return archivableDependentCodes();
    }

    /** Statuses that forbid ordinary updates / tombstone. */
    public static String[] immutableMutationCodes() {
        return new String[] { ARCHIVED.code(), TOMBSTONED.code() };
    }
}
