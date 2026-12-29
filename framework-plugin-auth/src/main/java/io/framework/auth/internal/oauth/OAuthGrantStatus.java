package io.framework.auth.internal.oauth;

/** Stable status codes persisted on fw_auth_oauth_grant. */
public enum OAuthGrantStatus {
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
