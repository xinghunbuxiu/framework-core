package io.framework.auth.internal.oauth;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Safe failure metadata for recording OAuth code exchange rejection after rollback. */
final class OAuthAuthorizationCodeExchangeException extends ResponseStatusException {
    private final UUID authorizationCodeId;
    private final UUID grantId;
    private final String clientId;
    private final String outcome;
    private final String reasonCode;

    public OAuthAuthorizationCodeExchangeException(
            HttpStatus status,
            String message,
            String clientId,
            UUID authorizationCodeId,
            UUID grantId,
            String outcome,
            String reasonCode) {
        super(status, message);
        this.clientId = clientId;
        this.authorizationCodeId = authorizationCodeId;
        this.grantId = grantId;
        this.outcome = outcome;
        this.reasonCode = reasonCode;
    }

    public UUID authorizationCodeId() {
        return authorizationCodeId;
    }

    public UUID grantId() {
        return grantId;
    }

    public String clientId() {
        return clientId;
    }

    public String outcome() {
        return outcome;
    }

    public String reasonCode() {
        return reasonCode;
    }
}
