package io.framework.core.auth;

import io.framework.api.security.AuthenticatedContext;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.UUID;

@Repository
public class AuthorizationDecisionAuditRepository {
    private final DSLContext dsl;

    public AuthorizationDecisionAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void append(UUID targetNodeId, String actionId, AuthenticatedContext context,
                       String decision, String reasonCode, OffsetDateTime evaluatedAt) {
        append(targetNodeId, actionId, context, decision, reasonCode, evaluatedAt, null);
    }

    public void append(UUID targetNodeId, String actionId, AuthenticatedContext context,
                       String decision, String reasonCode, OffsetDateTime evaluatedAt,
                       UUID correlationId) {
        UUID appNodeId = appNodeId(context);
        dsl.execute("""
            INSERT INTO fw_authz_decision_event
                (id,target_node_id,action_id,service_identity_node_id,app_node_id,
                 human_node_id,client_id,decision,reason_code,evaluated_at,correlation_id)
            VALUES (?,?,?,?,?,?,?,?,?,?::timestamptz,?)
            """,
            UUID.randomUUID(), targetNodeId, actionId,
            context == null ? null : context.serviceNodeId(),
            appNodeId,
            context == null ? null : context.humanNodeId(),
            context == null ? null : context.clientId(),
            decision, reasonCode, evaluatedAt, correlationId);
    }

    private UUID appNodeId(AuthenticatedContext context) {
        if (context == null) return null;
        Object value = context.attributes().get("appNodeId");
        if (!(value instanceof String text) || text.isBlank()) return null;
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
