package io.framework.auth.internal.oauth;

import org.springframework.http.HttpStatus;

/** RFC 7591 error with an explicit HTTP status and stable audit reason. */
public final class OAuthDynamicClientRegistrationException extends RuntimeException {
    private final HttpStatus status;
    private final String error;
    private final String auditReason;

    public OAuthDynamicClientRegistrationException(HttpStatus status, String error,
                                                   String description, String auditReason) {
        super(description);
        this.status = status;
        this.error = error;
        this.auditReason = auditReason;
    }

    public HttpStatus status() {
        return status;
    }

    public String error() {
        return error;
    }

    public String auditReason() {
        return auditReason;
    }
}
