package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_OAUTH_GRANT_AUDIT_EVENT;

import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Strict transaction-participating persistence for OAuth grant lifecycle changes. */
@Repository
public class OAuthGrantAuditRepository {
    private final DSLContext dsl;

    public OAuthGrantAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void appendCreated(
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            UUID correlationId) {
        append(
                grantId,
                clientId,
                humanNodeId,
                humanSessionId,
                "HUMAN",
                humanNodeId,
                null,
                null,
                null,
                null,
                "CREATE",
                null,
                "ACTIVE",
                "HUMAN_CONSENT_APPROVED",
                correlationId);
    }

    public void appendSessionRevoked(
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            UUID correlationId) {
        append(
                grantId,
                clientId,
                humanNodeId,
                humanSessionId,
                "SYSTEM",
                null,
                "HUMAN_SESSION_TEARDOWN",
                null,
                null,
                null,
                "REVOKE_SESSION",
                "ACTIVE",
                "REVOKED",
                "HUMAN_SESSION_TEARDOWN",
                correlationId);
    }

    public void appendRefreshFamilyRevoked(
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            RefreshRevocationReason reason,
            UUID correlationId) {
        append(
                grantId,
                clientId,
                humanNodeId,
                humanSessionId,
                "SYSTEM",
                null,
                "OAUTH_REFRESH_SECURITY",
                null,
                null,
                null,
                "REVOKE_REFRESH_FAMILY",
                "ACTIVE",
                "REVOKED",
                reason.code(),
                correlationId);
    }

    public void appendClientRevoked(
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            UUID accessTokenId,
            UUID refreshTokenId,
            UUID correlationId) {
        if ((accessTokenId == null) == (refreshTokenId == null))
            throw new IllegalArgumentException("Exactly one triggering OAuth token ID is required");
        append(
                grantId,
                clientId,
                humanNodeId,
                humanSessionId,
                "OAUTH_CLIENT",
                null,
                null,
                clientId,
                accessTokenId,
                refreshTokenId,
                "REVOKE_CLIENT",
                "ACTIVE",
                "REVOKED",
                "RFC7009_CLIENT_REQUESTED_REVOCATION",
                correlationId);
    }

    public void appendSystemExpired(
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            UUID correlationId) {
        append(
                grantId,
                clientId,
                humanNodeId,
                humanSessionId,
                "SYSTEM",
                null,
                "AUTH_NATURAL_EXPIRY",
                null,
                null,
                null,
                "EXPIRE",
                "ACTIVE",
                "EXPIRED",
                "GRANT_EXPIRED",
                correlationId);
    }

    private void append(
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            String actorType,
            UUID actorNodeId,
            String actorSystemCode,
            String actorClientId,
            UUID triggerAccessTokenId,
            UUID triggerRefreshTokenId,
            String operation,
            String beforeStatus,
            String afterStatus,
            String reasonCode,
            UUID correlationId) {
        dsl.insertInto(FW_AUTH_OAUTH_GRANT_AUDIT_EVENT)
                .columns(
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.GRANT_ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.CLIENT_ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.HUMAN_NODE_ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.HUMAN_SESSION_ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.ACTOR_TYPE,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.ACTOR_NODE_ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.ACTOR_SYSTEM_CODE,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.ACTOR_CLIENT_ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.TRIGGER_ACCESS_TOKEN_ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.TRIGGER_REFRESH_TOKEN_ID,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.OPERATION,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.BEFORE_STATUS,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.AFTER_STATUS,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.REASON_CODE,
                        FW_AUTH_OAUTH_GRANT_AUDIT_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        grantId,
                        clientId,
                        humanNodeId,
                        humanSessionId,
                        actorType,
                        actorNodeId,
                        actorSystemCode,
                        actorClientId,
                        triggerAccessTokenId,
                        triggerRefreshTokenId,
                        operation,
                        beforeStatus,
                        afterStatus,
                        reasonCode,
                        correlationId)
                .execute();
    }

    public enum RefreshRevocationReason {
        REFRESH_REUSE_DETECTED("REFRESH_REUSE_DETECTED"),
        REFRESH_ROTATION_CONFLICT("REFRESH_ROTATION_CONFLICT");

        private final String code;

        RefreshRevocationReason(String code) {
            this.code = code;
        }

        String code() {
            return code;
        }
    }
}
