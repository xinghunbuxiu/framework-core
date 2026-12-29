package io.framework.auth.internal.oauth;

/** Persisted source of an OAuth client registration. */
public enum OAuthClientRegistrationSource {
    ADMIN,
    DYNAMIC;

    public String code() {
        return name();
    }
}
