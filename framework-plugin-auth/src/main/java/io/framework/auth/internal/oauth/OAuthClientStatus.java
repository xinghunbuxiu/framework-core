package io.framework.auth.internal.oauth;

/** Stable status codes persisted on fw_auth_oauth_client. */
public enum OAuthClientStatus {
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
