package io.framework.core.observability;

import static io.framework.core.jooq.Tables.FW_RUNTIME_EVENT;

import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Best-effort persistence for structured runtime events.
 *
 * <p>Runtime diagnostics must never change the outcome of the business operation being observed.
 * Sensitive request data and exception messages are not accepted.
 */
@Component
public class RuntimeEventRecorder implements io.framework.api.security.AuthenticationEvents {

    private static final String COMPONENT_GATE = "GATE";

    private static final String COMPONENT_AUTH = "AUTH";

    private static final Logger LOGGER = LoggerFactory.getLogger(RuntimeEventRecorder.class);

    private final DSLContext dsl;

    public RuntimeEventRecorder(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void recordGateInvocation(
            UUID correlationId,
            String actionId,
            AuthenticatedContext context,
            Outcome outcome,
            String reasonCode,
            long durationMs) {
        if (correlationId == null) return;
        try {
            UUID humanNodeId = context == null ? null : context.humanNodeId();
            UUID serviceIdentityNodeId = context == null ? null : context.serviceNodeId();
            UUID appNodeId = appNodeId(context);
            String safeReasonCode = bounded(reasonCode, 100);
            dsl.insertInto(FW_RUNTIME_EVENT)
                    .columns(
                            FW_RUNTIME_EVENT.ID,
                            FW_RUNTIME_EVENT.OCCURRED_AT,
                            FW_RUNTIME_EVENT.EVENT_TYPE,
                            FW_RUNTIME_EVENT.SEVERITY,
                            FW_RUNTIME_EVENT.CORRELATION_ID,
                            FW_RUNTIME_EVENT.COMPONENT,
                            FW_RUNTIME_EVENT.OPERATION,
                            FW_RUNTIME_EVENT.OUTCOME,
                            FW_RUNTIME_EVENT.REASON_CODE,
                            FW_RUNTIME_EVENT.DURATION_MS,
                            FW_RUNTIME_EVENT.HUMAN_NODE_ID,
                            FW_RUNTIME_EVENT.APP_NODE_ID,
                            FW_RUNTIME_EVENT.SERVICE_IDENTITY_NODE_ID,
                            FW_RUNTIME_EVENT.DIAGNOSTIC_MESSAGE)
                    .values(
                            UUID.randomUUID(),
                            OffsetDateTime.now(ZoneOffset.UTC),
                            RuntimeEventType.GATE_INVOCATION.code(),
                            outcome == Outcome.SUCCEEDED
                                    ? RuntimeEventSeverity.INFO.code()
                                    : RuntimeEventSeverity.WARN.code(),
                            correlationId,
                            COMPONENT_GATE,
                            bounded(actionId, 150),
                            outcome.name(),
                            safeReasonCode,
                            Math.max(0, durationMs),
                            humanNodeId,
                            appNodeId,
                            serviceIdentityNodeId,
                            outcome == Outcome.SUCCEEDED
                                    ? "Gate action completed"
                                    : "Gate action did not complete")
                    .execute();
        } catch (RuntimeException exception) {
            // Do not log exception messages: database errors may contain sensitive values.
            LOGGER.warn("Runtime event persistence failed; business execution is unaffected");
        }
    }

    public void recordSecurityDecision(
            UUID correlationId,
            String actionId,
            AuthenticatedContext context,
            boolean accepted,
            Integer httpStatus,
            String reasonCode,
            long durationMs) {
        if (correlationId == null) return;
        try {
            UUID humanNodeId = context == null ? null : context.humanNodeId();
            UUID serviceIdentityNodeId = context == null ? null : context.serviceNodeId();
            UUID appNodeId = appNodeId(context);
            dsl.insertInto(FW_RUNTIME_EVENT)
                    .columns(
                            FW_RUNTIME_EVENT.ID,
                            FW_RUNTIME_EVENT.OCCURRED_AT,
                            FW_RUNTIME_EVENT.EVENT_TYPE,
                            FW_RUNTIME_EVENT.SEVERITY,
                            FW_RUNTIME_EVENT.CORRELATION_ID,
                            FW_RUNTIME_EVENT.COMPONENT,
                            FW_RUNTIME_EVENT.OPERATION,
                            FW_RUNTIME_EVENT.OUTCOME,
                            FW_RUNTIME_EVENT.REASON_CODE,
                            FW_RUNTIME_EVENT.HTTP_STATUS,
                            FW_RUNTIME_EVENT.DURATION_MS,
                            FW_RUNTIME_EVENT.HUMAN_NODE_ID,
                            FW_RUNTIME_EVENT.APP_NODE_ID,
                            FW_RUNTIME_EVENT.SERVICE_IDENTITY_NODE_ID,
                            FW_RUNTIME_EVENT.DIAGNOSTIC_MESSAGE)
                    .values(
                            UUID.randomUUID(),
                            OffsetDateTime.now(ZoneOffset.UTC),
                            RuntimeEventType.SECURITY_DECISION.code(),
                            accepted
                                    ? RuntimeEventSeverity.INFO.code()
                                    : RuntimeEventSeverity.WARN.code(),
                            correlationId,
                            COMPONENT_AUTH,
                            bounded(actionId, 150),
                            accepted ? Outcome.SUCCEEDED.name() : Outcome.REJECTED.name(),
                            bounded(reasonCode, 100),
                            httpStatus == null ? null : httpStatus.shortValue(),
                            Math.max(0, durationMs),
                            humanNodeId,
                            appNodeId,
                            serviceIdentityNodeId,
                            accepted
                                    ? "Gate authentication and authorization accepted"
                                    : "Gate authentication or authorization rejected")
                    .execute();
        } catch (RuntimeException exception) {
            LOGGER.warn(
                    "Runtime security event persistence failed; security response is unaffected");
        }
    }

    /** Best-effort Auth/OAuth lifecycle event. Never accepts secrets, passwords, or raw tokens. */
    public void recordAuthEvent(
            UUID correlationId,
            String component,
            String operation,
            Outcome outcome,
            String reasonCode,
            UUID humanNodeId,
            UUID serviceIdentityNodeId,
            Integer httpStatus) {
        if (operation == null || operation.isBlank() || outcome == null) return;
        if (component == null || component.isBlank()) return;
        try {
            dsl.insertInto(FW_RUNTIME_EVENT)
                    .columns(
                            FW_RUNTIME_EVENT.ID,
                            FW_RUNTIME_EVENT.OCCURRED_AT,
                            FW_RUNTIME_EVENT.EVENT_TYPE,
                            FW_RUNTIME_EVENT.SEVERITY,
                            FW_RUNTIME_EVENT.CORRELATION_ID,
                            FW_RUNTIME_EVENT.COMPONENT,
                            FW_RUNTIME_EVENT.OPERATION,
                            FW_RUNTIME_EVENT.OUTCOME,
                            FW_RUNTIME_EVENT.REASON_CODE,
                            FW_RUNTIME_EVENT.HTTP_STATUS,
                            FW_RUNTIME_EVENT.DURATION_MS,
                            FW_RUNTIME_EVENT.HUMAN_NODE_ID,
                            FW_RUNTIME_EVENT.APP_NODE_ID,
                            FW_RUNTIME_EVENT.SERVICE_IDENTITY_NODE_ID)
                    .values(
                            UUID.randomUUID(),
                            OffsetDateTime.now(ZoneOffset.UTC),
                            RuntimeEventType.AUTH_LIFECYCLE.code(),
                            outcome == Outcome.SUCCEEDED || outcome == Outcome.OBSERVED
                                    ? RuntimeEventSeverity.INFO.code()
                                    : RuntimeEventSeverity.WARN.code(),
                            correlationId,
                            bounded(component, 100),
                            bounded(operation, 150),
                            outcome.name(),
                            bounded(reasonCode, 100),
                            httpStatus == null ? null : httpStatus.shortValue(),
                            null,
                            humanNodeId,
                            null,
                            serviceIdentityNodeId)
                    .execute();
        } catch (RuntimeException exception) {
            LOGGER.warn("Runtime auth event persistence failed; security response is unaffected");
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
}
