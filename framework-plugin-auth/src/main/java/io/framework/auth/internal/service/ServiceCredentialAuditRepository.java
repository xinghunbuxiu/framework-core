package io.framework.auth.internal.service;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT;

import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Strict, transaction-participating persistence for SERVICE credential lifecycle facts. */
@Repository
public class ServiceCredentialAuditRepository {
    private final DSLContext dsl;

    public ServiceCredentialAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    /**
     * Appends one lifecycle fact. Exceptions deliberately propagate so the enclosing credential
     * state transaction is rolled back when the audit row cannot be stored.
     */
    public void append(Event event) {
        dsl.insertInto(FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT)
                .columns(
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.ID,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.CREDENTIAL_ID,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.RELATED_CREDENTIAL_ID,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.ACTOR_TYPE,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.ACTOR_NODE_ID,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.ACTOR_SYSTEM_CODE,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.OPERATION,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.BEFORE_STATUS,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.AFTER_STATUS,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.REASON_CODE,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.APP_NODE_ID,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.INSTANCE_NODE_ID,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.IDENTITY_NODE_ID,
                        FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        event.credentialId(),
                        event.relatedCredentialId(),
                        event.actorType(),
                        event.actorNodeId(),
                        event.actorSystemCode(),
                        event.operation(),
                        event.beforeStatus(),
                        event.afterStatus(),
                        event.reasonCode(),
                        event.appNodeId(),
                        event.instanceNodeId(),
                        event.identityNodeId(),
                        event.correlationId())
                .execute();
    }

    public record Event(
            UUID credentialId,
            UUID relatedCredentialId,
            String actorType,
            UUID actorNodeId,
            String actorSystemCode,
            String operation,
            String beforeStatus,
            String afterStatus,
            String reasonCode,
            UUID appNodeId,
            UUID instanceNodeId,
            UUID identityNodeId,
            UUID correlationId) {}
}
