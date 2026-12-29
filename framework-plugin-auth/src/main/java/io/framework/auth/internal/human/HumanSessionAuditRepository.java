package io.framework.auth.internal.human;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION_AUDIT_EVENT;

import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Strict transaction-participating persistence for HUMAN session lifecycle transitions. */
@Repository
public class HumanSessionAuditRepository {
    private final DSLContext dsl;

    public HumanSessionAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void appendCreated(
            UUID sessionId, UUID humanNodeId, UUID credentialId, UUID correlationId) {
        append(
                sessionId,
                humanNodeId,
                credentialId,
                "HUMAN",
                humanNodeId,
                null,
                "CREATE",
                null,
                "ACTIVE",
                "LOGIN_SUCCEEDED",
                correlationId);
    }

    public void appendHumanRevoked(
            UUID sessionId,
            UUID humanNodeId,
            UUID credentialId,
            RevocationReason reason,
            UUID correlationId) {
        append(
                sessionId,
                humanNodeId,
                credentialId,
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
            UUID sessionId,
            UUID humanNodeId,
            UUID credentialId,
            SecurityRevocationReason reason,
            UUID correlationId) {
        append(
                sessionId,
                humanNodeId,
                credentialId,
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
            UUID sessionId, UUID humanNodeId, UUID credentialId, UUID correlationId) {
        append(
                sessionId,
                humanNodeId,
                credentialId,
                "SYSTEM",
                null,
                "AUTH_NATURAL_EXPIRY",
                "EXPIRE",
                "ACTIVE",
                "EXPIRED",
                "SESSION_EXPIRED",
                correlationId);
    }

    private void append(
            UUID sessionId,
            UUID humanNodeId,
            UUID credentialId,
            String actorType,
            UUID actorNodeId,
            String actorSystemCode,
            String operation,
            String beforeStatus,
            String afterStatus,
            String reasonCode,
            UUID correlationId) {
        dsl.insertInto(FW_AUTH_HUMAN_SESSION_AUDIT_EVENT)
                .columns(
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.ID,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.SESSION_ID,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.HUMAN_NODE_ID,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.CREDENTIAL_ID,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.ACTOR_TYPE,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.ACTOR_NODE_ID,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.ACTOR_SYSTEM_CODE,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.OPERATION,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.BEFORE_STATUS,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.AFTER_STATUS,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.REASON_CODE,
                        FW_AUTH_HUMAN_SESSION_AUDIT_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        sessionId,
                        humanNodeId,
                        credentialId,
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

    public enum RevocationReason {
        USER_LOGOUT("USER_LOGOUT"),
        SESSION_REPLACED("SESSION_REPLACED");

        private final String code;

        RevocationReason(String code) {
            this.code = code;
        }

        String code() {
            return code;
        }
    }

    public enum SecurityRevocationReason {
        REFRESH_REUSE_DETECTED("REFRESH_REUSE_DETECTED", "HUMAN_REFRESH_SECURITY"),
        REFRESH_ROTATION_CONFLICT("REFRESH_ROTATION_CONFLICT", "HUMAN_REFRESH_SECURITY"),
        PASSWORD_CHANGED("PASSWORD_CHANGED", "HUMAN_CREDENTIAL_LIFECYCLE");

        private final String code;
        private final String systemCode;

        SecurityRevocationReason(String code, String systemCode) {
            this.code = code;
            this.systemCode = systemCode;
        }

        String code() {
            return code;
        }

        String systemCode() {
            return systemCode;
        }
    }
}
