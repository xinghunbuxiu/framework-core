package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT;

import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Strict transaction-participating persistence for OAuth client lifecycle changes. */
@Repository
public class OAuthClientAuditRepository {
    private final DSLContext dsl;

    public OAuthClientAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void append(Event event) {
        dsl.insertInto(FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT)
                .columns(
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.ID,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.CLIENT_RECORD_ID,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.CLIENT_ID,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.ACTOR_TYPE,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.ACTOR_NODE_ID,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.OPERATION,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.BEFORE_STATUS,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.AFTER_STATUS,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.BEFORE_REVISION,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.AFTER_REVISION,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.REASON_CODE,
                        FW_AUTH_OAUTH_CLIENT_AUDIT_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        event.clientRecordId(),
                        event.clientId(),
                        event.actorType(),
                        event.actorNodeId(),
                        event.operation(),
                        event.beforeStatus(),
                        event.afterStatus(),
                        event.beforeRevision(),
                        event.afterRevision(),
                        event.reasonCode(),
                        event.correlationId())
                .execute();
    }

    public record Event(
            UUID clientRecordId,
            String clientId,
            String actorType,
            UUID actorNodeId,
            String operation,
            String beforeStatus,
            String afterStatus,
            Long beforeRevision,
            long afterRevision,
            String reasonCode,
            UUID correlationId) {}
}
