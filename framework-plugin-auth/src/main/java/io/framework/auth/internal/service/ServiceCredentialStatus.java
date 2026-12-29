package io.framework.auth.internal.service;

/** Stable status codes persisted on fw_auth_client_credential. */
public enum ServiceCredentialStatus {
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
