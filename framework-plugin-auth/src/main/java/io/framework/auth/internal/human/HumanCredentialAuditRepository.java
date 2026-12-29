package io.framework.auth.internal.human;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Strict transaction-participating persistence for HUMAN password credential transitions. */
@Repository
public class HumanCredentialAuditRepository {
    private static final String PROVISIONING_ACTOR = "HUMAN_IDENTITY_PROVISIONING";
    private static final String POLICY_ACTOR = "HUMAN_AUTHENTICATION_POLICY";

    private final DSLContext dsl;

    public HumanCredentialAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void appendCreated(UUID credentialId, UUID humanNodeId, UUID correlationId) {
        append(
                credentialId,
                humanNodeId,
                "SYSTEM",
                null,
                PROVISIONING_ACTOR,
                "CREATE",
                null,
                "ACTIVE",
                null,
                0,
                null,
                null,
                "IDENTITY_PROVISIONED",
                correlationId);
    }

    public void appendLocked(
            UUID credentialId,
            UUID humanNodeId,
            String beforeStatus,
            int beforeFailedAttempts,
            OffsetDateTime beforeLockedUntil,
            int afterFailedAttempts,
            OffsetDateTime afterLockedUntil,
            UUID correlationId) {
        append(
                credentialId,
                humanNodeId,
                "SYSTEM",
                null,
                POLICY_ACTOR,
                "LOCK",
                beforeStatus,
                "ACTIVE",
                beforeFailedAttempts,
                afterFailedAttempts,
                beforeLockedUntil,
                afterLockedUntil,
                "FAILED_ATTEMPTS_THRESHOLD_REACHED",
                correlationId);
    }

    public void appendUnlocked(
            UUID credentialId,
            UUID humanNodeId,
            String beforeStatus,
            int beforeFailedAttempts,
            OffsetDateTime beforeLockedUntil,
            UUID correlationId) {
        append(
                credentialId,
                humanNodeId,
                "SYSTEM",
                null,
                POLICY_ACTOR,
                "UNLOCK",
                beforeStatus,
                "ACTIVE",
                beforeFailedAttempts,
                0,
                beforeLockedUntil,
                null,
                "SUCCESSFUL_AUTHENTICATION_AFTER_LOCK_EXPIRY",
                correlationId);
    }

    public void appendPasswordChanged(
            UUID credentialId,
            UUID humanNodeId,
            int beforeFailedAttempts,
            OffsetDateTime beforeLockedUntil,
            UUID correlationId) {
        append(
                credentialId,
                humanNodeId,
                "HUMAN",
                humanNodeId,
                null,
                "CHANGE_PASSWORD",
                "ACTIVE",
                "ACTIVE",
                beforeFailedAttempts,
                0,
                beforeLockedUntil,
                null,
                "PASSWORD_CHANGED",
                correlationId);
    }

    private void append(
            UUID credentialId,
            UUID humanNodeId,
            String actorType,
            UUID actorNodeId,
            String actorSystemCode,
            String operation,
            String beforeStatus,
            String afterStatus,
            Integer beforeFailedAttempts,
            int afterFailedAttempts,
            OffsetDateTime beforeLockedUntil,
            OffsetDateTime afterLockedUntil,
            String reasonCode,
            UUID correlationId) {
        dsl.insertInto(FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT)
                .columns(
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.ID,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.CREDENTIAL_ID,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.HUMAN_NODE_ID,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.ACTOR_TYPE,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.ACTOR_NODE_ID,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.ACTOR_SYSTEM_CODE,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.OPERATION,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.BEFORE_STATUS,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.AFTER_STATUS,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.BEFORE_FAILED_ATTEMPTS,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.AFTER_FAILED_ATTEMPTS,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.BEFORE_LOCKED_UNTIL,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.AFTER_LOCKED_UNTIL,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.REASON_CODE,
                        FW_AUTH_HUMAN_CREDENTIAL_AUDIT_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        credentialId,
                        humanNodeId,
                        actorType,
                        actorNodeId,
                        actorSystemCode,
                        operation,
                        beforeStatus,
                        afterStatus,
                        beforeFailedAttempts,
                        afterFailedAttempts,
                        beforeLockedUntil,
                        afterLockedUntil,
                        reasonCode,
                        correlationId)
                .execute();
    }
}
