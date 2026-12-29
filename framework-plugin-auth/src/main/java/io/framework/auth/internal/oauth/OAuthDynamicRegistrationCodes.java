package io.framework.auth.internal.oauth;

/** Protocol, persistence and audit codes for controlled dynamic registration. */
public final class OAuthDynamicRegistrationCodes {
    public static final String ERROR_INVALID_REDIRECT_URI = "invalid_redirect_uri";
    public static final String ERROR_INVALID_CLIENT_METADATA = "invalid_client_metadata";
    public static final String ERROR_RATE_LIMITED = "registration_rate_limited";
    public static final String OUTCOME_PENDING = "PENDING";
    public static final String OUTCOME_REGISTERED = "REGISTERED";
    public static final String OUTCOME_REJECTED = "REJECTED";
    public static final String REASON_INVALID_REDIRECT_URI = "INVALID_REDIRECT_URI";
    public static final String REASON_INVALID_CLIENT_METADATA = "INVALID_CLIENT_METADATA";

    private OAuthDynamicRegistrationCodes() {}
}
