package io.framework.auth.internal.human;

/** Stable status codes persisted on fw_auth_human_credential. */
public enum HumanCredentialStatus {
    ACTIVE,
    SUSPENDED,
    REVOKED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
