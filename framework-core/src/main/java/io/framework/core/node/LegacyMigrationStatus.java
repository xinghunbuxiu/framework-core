package io.framework.core.node;

/** Stable migration_status codes on fw_auth_legacy_authorization_migration. */
public enum LegacyMigrationStatus {
    PENDING,
    CONVERTED,
    REJECTED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
