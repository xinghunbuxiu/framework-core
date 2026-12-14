package io.framework.core.observability;

import io.framework.api.security.AuthenticatedContext;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import static io.framework.core.observability.ObservabilityTables.APP_NODE_ID;
import static io.framework.core.observability.ObservabilityTables.COMPONENT;
import static io.framework.core.observability.ObservabilityTables.COMPONENT_AUTH;
import static io.framework.core.observability.ObservabilityTables.COMPONENT_GATE;
import static io.framework.core.observability.ObservabilityTables.CORRELATION_ID;
import static io.framework.core.observability.ObservabilityTables.DIAGNOSTIC_MESSAGE;
import static io.framework.core.observability.ObservabilityTables.DURATION_MS;
import static io.framework.core.observability.ObservabilityTables.EVENT;
import static io.framework.core.observability.ObservabilityTables.EVENT_TYPE;
import static io.framework.core.observability.ObservabilityTables.HTTP_STATUS;
import static io.framework.core.observability.ObservabilityTables.HUMAN_NODE_ID;
import static io.framework.core.observability.ObservabilityTables.ID;
import static io.framework.core.observability.ObservabilityTables.OCCURRED_AT;
import static io.framework.core.observability.ObservabilityTables.OPERATION;
import static io.framework.core.observability.ObservabilityTables.OUTCOME;
import static io.framework.core.observability.ObservabilityTables.REASON_CODE;
import static io.framework.core.observability.ObservabilityTables.SERVICE_IDENTITY_NODE_ID;
import static io.framework.core.observability.ObservabilityTables.SEVERITY;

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
            dsl.insertInto(EVENT)
                .columns(ID, OCCURRED_AT, EVENT_TYPE, SEVERITY, CORRELATION_ID,
                    COMPONENT, OPERATION, OUTCOME, REASON_CODE, DURATION_MS,
                    HUMAN_NODE_ID, APP_NODE_ID, SERVICE_IDENTITY_NODE_ID, DIAGNOSTIC_MESSAGE)
                .values(
                    UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC),
                    RuntimeEventType.GATE_INVOCATION.code(),
                    outcome == Outcome.SUCCEEDED
                        ? RuntimeEventSeverity.INFO.code() : RuntimeEventSeverity.WARN.code(),
                    correlationId, COMPONENT_GATE, bounded(actionId, 150), outcome.name(),
                    safeReasonCode, Math.max(0, durationMs),
                    humanNodeId, appNodeId, serviceIdentityNodeId,
                    outcome == Outcome.SUCCEEDED ? "Gate action completed" : "Gate action did not complete")
                .execute();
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
            dsl.insertInto(EVENT)
                .columns(ID, OCCURRED_AT, EVENT_TYPE, SEVERITY, CORRELATION_ID,
                    COMPONENT, OPERATION, OUTCOME, REASON_CODE, HTTP_STATUS, DURATION_MS,
                    HUMAN_NODE_ID, APP_NODE_ID, SERVICE_IDENTITY_NODE_ID, DIAGNOSTIC_MESSAGE)
                .values(
                    UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC),
                    RuntimeEventType.SECURITY_DECISION.code(),
                    accepted ? RuntimeEventSeverity.INFO.code() : RuntimeEventSeverity.WARN.code(),
                    correlationId, COMPONENT_AUTH, bounded(actionId, 150),
                    accepted ? Outcome.SUCCEEDED.name() : Outcome.REJECTED.name(),
                    bounded(reasonCode, 100),
                    httpStatus == null ? null : httpStatus.shortValue(),
                    Math.max(0, durationMs),
                    humanNodeId, appNodeId, serviceIdentityNodeId,
                    accepted ? "Gate authentication and authorization accepted"
                        : "Gate authentication or authorization rejected")
                .execute();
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
            dsl.insertInto(EVENT)
                .columns(ID, OCCURRED_AT, EVENT_TYPE, SEVERITY, CORRELATION_ID,
                    COMPONENT, OPERATION, OUTCOME, REASON_CODE, HTTP_STATUS, DURATION_MS,
                    HUMAN_NODE_ID, APP_NODE_ID, SERVICE_IDENTITY_NODE_ID, DIAGNOSTIC_MESSAGE)
                .values(
                    UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC),
                    RuntimeEventType.AUTH_LIFECYCLE.code(),
                    outcome == Outcome.SUCCEEDED || outcome == Outcome.OBSERVED
                        ? RuntimeEventSeverity.INFO.code() : RuntimeEventSeverity.WARN.code(),
                    correlationId,
                    bounded(component == null || component.isBlank() ? COMPONENT_AUTH : component, 100),
                    bounded(operation, 150),
                    outcome.name(),
                    bounded(reasonCode, 100),
                    httpStatus == null ? null : httpStatus.shortValue(),
                    null,
                    humanNodeId,
                    null,
                    serviceIdentityNodeId,
                    bounded(diagnosticMessage, 1000))
                .execute();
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
        STARTED, SUCCEEDED, REJECTED, FAILED, OBSERVED;

        public boolean matches(String raw) {
            return name().equals(raw);
        }

        public static boolean isKnown(String raw) {
            if (raw == null) return false;
            for (Outcome outcome : values()) {
                if (outcome.matches(raw)) return true;
            }
            return false;
        }
    }
}
