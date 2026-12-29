package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT;

import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Transaction-participating audit of OAuth refresh-token issuance and rotation. */
@Repository
public class OAuthRefreshTokenAuditRepository {
    private final DSLContext dsl;

    public OAuthRefreshTokenAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void appendIssued(
            UUID tokenId,
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            UUID correlationId) {
        append(
                tokenId,
                null,
                grantId,
                clientId,
                humanNodeId,
                humanSessionId,
                "ISSUE",
                "AUTHORIZATION_CODE_EXCHANGE",
                correlationId);
    }

    public void appendRotated(
            UUID tokenId,
            UUID previousTokenId,
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            UUID correlationId) {
        if (previousTokenId == null || previousTokenId.equals(tokenId))
            throw new IllegalArgumentException("A distinct previous refresh-token ID is required");
        append(
                tokenId,
                previousTokenId,
                grantId,
                clientId,
                humanNodeId,
                humanSessionId,
                "ROTATE",
                "REFRESH_TOKEN_ROTATION",
                correlationId);
    }

    private void append(
            UUID tokenId,
            UUID previousTokenId,
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            String operation,
            String reasonCode,
            UUID correlationId) {
        dsl.insertInto(FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT)
                .columns(
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.ID,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.REFRESH_TOKEN_ID,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.PREVIOUS_REFRESH_TOKEN_ID,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.GRANT_ID,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.CLIENT_ID,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.HUMAN_NODE_ID,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.HUMAN_SESSION_ID,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.OPERATION,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.REASON_CODE,
                        FW_AUTH_OAUTH_REFRESH_TOKEN_AUDIT_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        tokenId,
                        previousTokenId,
                        grantId,
                        clientId,
                        humanNodeId,
                        humanSessionId,
                        operation,
                        reasonCode,
                        correlationId)
                .execute();
    }
}
