package io.framework.auth.internal.oauth;

/** Stable status codes persisted on fw_auth_oauth_pending_authorization. */
public enum OAuthPendingStatus {
    PENDING,
    APPROVED,
    DENIED,
    EXPIRED;

    public String code() {
        return name();
    }

    public boolean matches(String raw) {
        return code().equals(raw);
    }
}
