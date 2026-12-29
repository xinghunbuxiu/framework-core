package io.framework.auth.internal.human;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT;

import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Strict transaction-participating persistence for HUMAN Refresh Token transitions. */
@Repository
public class HumanRefreshTokenAuditRepository {
    private final DSLContext dsl;

    public HumanRefreshTokenAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void appendIssued(UUID tokenId, UUID sessionId, UUID humanNodeId, UUID correlationId) {
        append(
                tokenId,
                null,
                sessionId,
                humanNodeId,
                "HUMAN",
                humanNodeId,
                null,
                "ISSUE",
                null,
                "ACTIVE",
                "SESSION_CREATED",
                correlationId);
    }

    public void appendRotated(
            UUID previousTokenId,
            UUID replacementTokenId,
            UUID sessionId,
            UUID humanNodeId,
            UUID correlationId) {
        append(
                previousTokenId,
                replacementTokenId,
                sessionId,
                humanNodeId,
                "HUMAN",
                humanNodeId,
                null,
                "ROTATE",
                "ACTIVE",
                "ROTATED",
                "REFRESH_TOKEN_ROTATED",
                correlationId);
    }

    public void appendHumanRevoked(
            UUID tokenId,
            UUID sessionId,
            UUID humanNodeId,
            HumanSessionAuditRepository.RevocationReason reason,
            UUID correlationId) {
        append(
                tokenId,
                null,
                sessionId,
                humanNodeId,
                "HUMAN",
                humanNodeId,
                null,
                "REVOKE",
                "ACTIVE",
                "REVOKED",
                reason.code(),
                correlationId);
    }

    public void appendSystemRevoked(
            UUID tokenId,
            UUID sessionId,
            UUID humanNodeId,
            HumanSessionAuditRepository.SecurityRevocationReason reason,
            UUID correlationId) {
        append(
                tokenId,
                null,
                sessionId,
                humanNodeId,
                "SYSTEM",
                null,
                reason.systemCode(),
                "REVOKE",
                "ACTIVE",
                "REVOKED",
                reason.code(),
                correlationId);
    }

    public void appendSystemExpired(
            UUID tokenId, UUID sessionId, UUID humanNodeId, UUID correlationId) {
        append(
                tokenId,
                null,
                sessionId,
                humanNodeId,
                "SYSTEM",
                null,
                "AUTH_NATURAL_EXPIRY",
                "EXPIRE",
                "ACTIVE",
                "EXPIRED",
                "REFRESH_TOKEN_EXPIRED",
                correlationId);
    }

    private void append(
            UUID tokenId,
            UUID relatedTokenId,
            UUID sessionId,
            UUID humanNodeId,
            String actorType,
            UUID actorNodeId,
            String actorSystemCode,
            String operation,
            String beforeStatus,
            String afterStatus,
            String reasonCode,
            UUID correlationId) {
        dsl.insertInto(FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT)
                .columns(
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.TOKEN_ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.RELATED_TOKEN_ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.SESSION_ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.HUMAN_NODE_ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.ACTOR_TYPE,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.ACTOR_NODE_ID,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.ACTOR_SYSTEM_CODE,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.OPERATION,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.BEFORE_STATUS,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.AFTER_STATUS,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.REASON_CODE,
                        FW_AUTH_HUMAN_REFRESH_TOKEN_AUDIT_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        tokenId,
                        relatedTokenId,
                        sessionId,
                        humanNodeId,
                        actorType,
                        actorNodeId,
                        actorSystemCode,
                        operation,
                        beforeStatus,
                        afterStatus,
                        reasonCode,
                        correlationId)
                .execute();
    }
}
