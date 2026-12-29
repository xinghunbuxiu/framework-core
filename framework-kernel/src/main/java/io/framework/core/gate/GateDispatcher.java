package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.framework.api.app.AppScope;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.NodeAvailability;
import io.framework.core.observability.RuntimeEventRecorder;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.server.ResponseStatusException;

@Service
public class GateDispatcher {
    private final GateRegistry registry;
    private final InvocationSecurity security;
    private final NodeAvailability nodeAvailability;
    private final RuntimeEventRecorder runtimeEvents;
    private final JsonSchemaFactory schemas =
            JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);

    @Autowired
    public GateDispatcher(
            GateRegistry registry,
            InvocationSecurity security,
            NodeAvailability nodeAvailability,
            RuntimeEventRecorder runtimeEvents) {
        this.registry = registry;
        this.security = security;
        this.nodeAvailability = nodeAvailability;
        this.runtimeEvents = runtimeEvents;
    }

    /** Kept for isolated dispatcher tests that do not boot the Spring context. */
    GateDispatcher(
            GateRegistry registry, InvocationSecurity security, NodeAvailability nodeAvailability) {
        this(registry, security, nodeAvailability, null);
    }

    public JsonNode dispatch(InvocationRequest request) {
        long startedAt = System.nanoTime();
        AuthenticatedContext[] authenticated = new AuthenticatedContext[1];
        try {
            JsonNode result = dispatchInternal(request, authenticated);
            if (runtimeEvents != null && request != null) {
                runtimeEvents.recordGateInvocation(
                        request.correlationId(),
                        request.action(),
                        authenticated[0],
                        RuntimeEventRecorder.Outcome.SUCCEEDED,
                        null,
                        elapsedMillis(startedAt));
            }
            return result;
        } catch (RuntimeException exception) {
            if (runtimeEvents != null && request != null) {
                runtimeEvents.recordGateInvocation(
                        request.correlationId(),
                        request.action(),
                        authenticated[0],
                        RuntimeEventRecorder.Outcome.FAILED,
                        exception.getClass().getSimpleName(),
                        elapsedMillis(startedAt));
            }
            throw exception;
        }
    }

    private JsonNode dispatchInternal(
            InvocationRequest request, AuthenticatedContext[] authenticated) {
        if (request == null || request.action() == null || request.action().isBlank())
            throw new IllegalArgumentException("action is required");

        GateRuntimeRegistry.InvocationLease lease = registry.acquire(request.action());
        if (lease == null) throw new UnknownEntryException(request.action());
        try (lease) {
            GateRegistry.RegisteredEntry registered = lease.entry();
            if (!nodeAvailability.isActive(registered.nodeId()))
                throw new ResponseStatusException(HttpStatus.GONE, "Target Node is not active");

            NodeManifest.Entry declaration = registered.declaration();
            if (declaration.exposure() != NodeManifest.Exposure.EXTERNAL)
                throw new EntryNotExposedException(request.action());

            validate(declaration.inputSchema(), request.input(), "input");
            AuthenticatedContext context = security.authenticateAndAuthorize(declaration, request);
            authenticated[0] = context;
            // ADR-0167: Core binds AppScope; Host stores isolate; plugins do not stamp owner.
            try (AppScope.Scope ignored = AppScope.open(context)) {
                JsonNode output = registered.handler().handle(request.input(), context);
                validate(declaration.outputSchema(), output, "output");
                return output;
            }
        }
    }

    private long elapsedMillis(long startedAt) {
        return Math.max(0, (System.nanoTime() - startedAt) / 1_000_000);
    }

    private void validate(
            com.fasterxml.jackson.databind.JsonNode schema, JsonNode value, String label) {
        Set<ValidationMessage> errors = schemas.getSchema(schema).validate(value);
        if (!errors.isEmpty()) {
            String detail =
                    errors.stream()
                            .map(ValidationMessage::getMessage)
                            .sorted()
                            .limit(8)
                            .collect(Collectors.joining("; "));
            throw new ContractViolationException(
                    label + " does not satisfy declared schema: " + detail);
        }
    }

    public static class UnknownEntryException extends RuntimeException {
        public UnknownEntryException(String action) {
            super("Unknown entry: " + action);
        }
    }

    public static class EntryNotExposedException extends RuntimeException {
        public EntryNotExposedException(String action) {
            super("Entry is not externally exposed: " + action);
        }
    }

    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public static class ContractViolationException extends RuntimeException {
        public ContractViolationException(String message) {
            super(message);
        }
    }
}
