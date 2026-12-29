package io.framework.auth.internal.oauth;

/** Stable client_type codes persisted on fw_auth_oauth_client. */
public enum OAuthClientType {
    PUBLIC,
    CONFIDENTIAL;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
