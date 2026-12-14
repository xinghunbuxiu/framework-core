package io.framework.core.observability;

import io.framework.api.security.AuthenticatedContext;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Best-effort persistence for structured runtime events.
 *
 * <p>Runtime diagnostics must never change the outcome of the business operation
 * being observed. Sensitive request data and exception messages are not accepted.</p>
 */
@Component
public class RuntimeEventRecorder {
    private static final Logger log = LoggerFactory.getLogger(RuntimeEventRecorder.class);
    private final DSLContext dsl;

    public RuntimeEventRecorder(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void recordGateInvocation(UUID correlationId, String actionId,
                                     AuthenticatedContext context, Outcome outcome,
                                     String reasonCode, long durationMs) {
        if (correlationId == null) return;
        try {
            UUID humanNodeId = context == null ? null : context.humanNodeId();
            UUID serviceIdentityNodeId = context == null ? null : context.serviceNodeId();
            UUID appNodeId = appNodeId(context);
            String safeReasonCode = bounded(reasonCode, 100);
            dsl.execute("""
                INSERT INTO fw_runtime_event
                    (id, occurred_at, event_type, severity, correlation_id,
                     component, operation, outcome, reason_code, duration_ms,
                     human_node_id, app_node_id, service_identity_node_id,
                     diagnostic_message)
                VALUES (?, ?::timestamptz, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC),
                "GATE_INVOCATION",
                outcome == Outcome.SUCCEEDED ? "INFO" : "WARN",
                correlationId, "GATE", bounded(actionId, 150), outcome.name(),
                safeReasonCode, Math.max(0, durationMs),
                humanNodeId, appNodeId, serviceIdentityNodeId,
                outcome == Outcome.SUCCEEDED ? "Gate action completed" : "Gate action did not complete");
        } catch (RuntimeException exception) {
            // Do not log exception messages: database errors may contain sensitive values.
            log.warn("Runtime event persistence failed; business execution is unaffected");
        }
    }

    public void recordSecurityDecision(UUID correlationId, String actionId,
                                       AuthenticatedContext context, boolean accepted,
                                       Integer httpStatus, String reasonCode, long durationMs) {
        if (correlationId == null) return;
        try {
            UUID humanNodeId = context == null ? null : context.humanNodeId();
            UUID serviceIdentityNodeId = context == null ? null : context.serviceNodeId();
            UUID appNodeId = appNodeId(context);
            dsl.execute("""
                INSERT INTO fw_runtime_event
                    (id, occurred_at, event_type, severity, correlation_id,
                     component, operation, outcome, reason_code, http_status, duration_ms,
                     human_node_id, app_node_id, service_identity_node_id, diagnostic_message)
                VALUES (?, ?::timestamptz, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC),
                "SECURITY_DECISION", accepted ? "INFO" : "WARN", correlationId,
                "AUTH", bounded(actionId, 150), accepted ? "SUCCEEDED" : "REJECTED",
                bounded(reasonCode, 100), httpStatus, Math.max(0, durationMs),
                humanNodeId, appNodeId, serviceIdentityNodeId,
                accepted ? "Gate authentication and authorization accepted"
                    : "Gate authentication or authorization rejected");
        } catch (RuntimeException exception) {
            log.warn("Runtime security event persistence failed; security response is unaffected");
        }
    }

    /**
     * Best-effort Auth/OAuth lifecycle event. Never accepts secrets, passwords, or raw tokens.
     */
    public void recordAuthEvent(UUID correlationId, String component, String operation,
                                Outcome outcome, String reasonCode, UUID humanNodeId,
                                UUID serviceIdentityNodeId, Integer httpStatus,
                                String diagnosticMessage) {
        if (correlationId == null || operation == null || operation.isBlank()) return;
        try {
            dsl.execute("""
                INSERT INTO fw_runtime_event
                    (id, occurred_at, event_type, severity, correlation_id,
                     component, operation, outcome, reason_code, http_status, duration_ms,
                     human_node_id, app_node_id, service_identity_node_id, diagnostic_message)
                VALUES (?, ?::timestamptz, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, NULL, ?, ?)
                """,
                UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC),
                "AUTH_LIFECYCLE",
                outcome == Outcome.SUCCEEDED || outcome == Outcome.OBSERVED ? "INFO" : "WARN",
                correlationId,
                bounded(component == null || component.isBlank() ? "AUTH" : component, 100),
                bounded(operation, 150),
                outcome.name(),
                bounded(reasonCode, 100),
                httpStatus,
                humanNodeId,
                serviceIdentityNodeId,
                bounded(diagnosticMessage, 1000));
        } catch (RuntimeException exception) {
            log.warn("Runtime auth event persistence failed; security response is unaffected");
        }
    }

    private UUID appNodeId(AuthenticatedContext context) {
        if (context == null || context.attributes() == null) return null;
        Object value = context.attributes().get("appNodeId");
        if (!(value instanceof String text) || text.isBlank()) return null;
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private String bounded(String value, int maxLength) {
        if (value == null || value.isBlank()) return null;
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    public enum Outcome {
        STARTED, SUCCEEDED, REJECTED, FAILED, OBSERVED
    }
}
