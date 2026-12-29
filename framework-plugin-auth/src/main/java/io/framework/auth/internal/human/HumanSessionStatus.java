package io.framework.auth.internal.human;

/** Stable status codes persisted on fw_auth_human_session. */
public enum HumanSessionStatus {
    ACTIVE,
    REVOKED,
    EXPIRED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
