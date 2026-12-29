package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.node.NodeArchivedEvent;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class GateRegistry {
    private static final String MANIFEST_VERSION = "1";
    private static final Pattern ACTION_PATTERN =
            Pattern.compile("[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+");

    public record RegisteredEntry(
            UUID nodeId, String nodeType, NodeManifest.Entry declaration, NodeHandler handler) {}

    private final JsonSchemaFactory schemas =
            JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    private final GateRuntimeRegistry runtime;

    public GateRegistry(GateRuntimeRegistry runtime) {
        this.runtime = runtime;
    }

    public record NodeRegistration(NodeManifest manifest, Map<String, NodeHandler> handlers) {
        public NodeRegistration {
            Objects.requireNonNull(manifest, "manifest");
            handlers = Map.copyOf(Objects.requireNonNull(handlers, "handlers"));
        }
    }

    public synchronized void register(NodeManifest manifest, Map<String, NodeHandler> handlers) {
        registerBatch(java.util.List.of(new NodeRegistration(manifest, handlers)));
    }

    /** Validates all contributed Nodes before publishing any action to Gate or Auth. */
    public synchronized void registerBatch(java.util.List<NodeRegistration> registrations) {
        if (registrations == null || registrations.isEmpty())
            throw new IllegalArgumentException("At least one Node registration is required");
        Map<UUID, java.util.List<String>> nodeActions = new HashMap<>();
        Map<String, RegisteredEntry> entries = new HashMap<>();
        Map<String, AuthPolicyRegistry.Policy> policies = new HashMap<>();
        for (NodeRegistration registration : registrations) {
            NodeManifest manifest = registration.manifest();
            validateManifest(manifest, registration.handlers());
            if (nodeActions.containsKey(manifest.nodeId()))
                throw new IllegalArgumentException("Duplicate Node ID in registration batch");
            java.util.List<String> actions =
                    manifest.entries().stream().map(NodeManifest.Entry::action).toList();
            nodeActions.put(manifest.nodeId(), actions);
            for (NodeManifest.Entry entry : manifest.entries()) {
                RegisteredEntry registered =
                        new RegisteredEntry(
                                manifest.nodeId(),
                                manifest.nodeType(),
                                entry,
                                registration.handlers().get(entry.action()));
                AuthPolicyRegistry.Policy policy =
                        new AuthPolicyRegistry.Policy(
                                manifest.nodeId(),
                                entry.clientAuthentication(),
                                entry.humanAuthentication(),
                                entry.authorization());
                if (entries.putIfAbsent(entry.action(), registered) != null
                        || policies.putIfAbsent(entry.action(), policy) != null)
                    throw new IllegalArgumentException(
                            "Duplicate action across plugin Node contributions: " + entry.action());
            }
        }
        runtime.publishBatch(nodeActions, entries, policies);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNodeArchived(NodeArchivedEvent event) {
        unregister(event.nodeId());
    }

    public synchronized void unregister(UUID nodeId) {
        runtime.unregister(nodeId);
    }

    public synchronized void unregisterBatch(java.util.List<UUID> nodeIds) {
        runtime.unregisterBatch(nodeIds);
    }

    public RegisteredEntry find(String action) {
        return runtime.findEntry(action);
    }

    public java.util.List<RegisteredEntry> externalEntries() {
        return runtime.entries().stream()
                .filter(entry -> entry.declaration().exposure() == NodeManifest.Exposure.EXTERNAL)
                .sorted(java.util.Comparator.comparing(entry -> entry.declaration().action()))
                .toList();
    }

    public GateRuntimeRegistry.InvocationLease acquire(String action) {
        return runtime.acquire(action);
    }

    public boolean awaitDrained(UUID nodeId, Duration timeout) throws InterruptedException {
        return runtime.awaitDrained(nodeId, timeout);
    }

    public int entryCount() {
        return runtime.entryCount();
    }

    private void validateManifest(NodeManifest manifest, Map<String, NodeHandler> handlers) {
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(handlers, "handlers");
        if (!MANIFEST_VERSION.equals(manifest.manifestVersion()))
            throw new IllegalArgumentException("Unsupported manifest version");
        if (manifest.nodeId() == null) throw new IllegalArgumentException("nodeId is required");
        if (manifest.nodeType() == null || manifest.nodeType().isBlank())
            throw new IllegalArgumentException("nodeType is required");
        if (manifest.entries() == null || manifest.entries().isEmpty())
            throw new IllegalArgumentException("manifest must declare at least one entry");

        var actions = new java.util.HashSet<String>();
        for (NodeManifest.Entry entry : manifest.entries()) {
            if (entry == null
                    || entry.action() == null
                    || !ACTION_PATTERN.matcher(entry.action()).matches())
                throw new IllegalArgumentException("Invalid action identifier");
            if (!actions.add(entry.action()))
                throw new IllegalArgumentException("Duplicate action in manifest");
            if (entry.exposure() == null
                    || entry.clientAuthentication() == null
                    || entry.humanAuthentication() == null
                    || entry.authorization() == null)
                throw new IllegalArgumentException(
                        "Entry exposure and security requirements are mandatory");
            assertSchema(entry.inputSchema(), "inputSchema");
            assertSchema(entry.outputSchema(), "outputSchema");
            if (!handlers.containsKey(entry.action()) || handlers.get(entry.action()) == null)
                throw new IllegalArgumentException("Missing handler for action: " + entry.action());
        }
        if (handlers.size() != actions.size() || !actions.containsAll(handlers.keySet()))
            throw new IllegalArgumentException("Handler keys must exactly match manifest actions");
    }

    private void assertSchema(JsonNode schema, String field) {
        if (schema == null || !schema.isObject())
            throw new IllegalArgumentException(field + " must be a JSON object");
        try {
            schemas.getSchema(schema);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid " + field + ": " + e.getMessage(), e);
        }
    }
}
