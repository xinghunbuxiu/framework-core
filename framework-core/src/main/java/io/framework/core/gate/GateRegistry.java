package io.framework.core.gate;

import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import io.framework.core.node.NodeArchivedEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

@Component
public class GateRegistry {
    private static final Pattern ACTION_PATTERN =
        Pattern.compile("[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+");
    private static final String MANIFEST_VERSION = "1";

    public record RegisteredEntry(
        UUID nodeId,
        String nodeType,
        NodeManifest.Entry declaration,
        NodeHandler handler
    ) {}

    private record Snapshot(Map<String, RegisteredEntry> entries, Map<UUID, List<String>> nodeActions) {}

    private final AtomicReference<Snapshot> snapshot =
        new AtomicReference<>(new Snapshot(Map.of(), Map.of()));
    private final JsonSchemaFactory schemas =
        JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    private final AuthPolicyRegistry authPolicies;

    public GateRegistry() {
        this(new AuthPolicyRegistry());
    }

    @Autowired
    public GateRegistry(AuthPolicyRegistry authPolicies) {
        this.authPolicies = authPolicies;
    }

    public synchronized void register(NodeManifest manifest, Map<String, NodeHandler> handlers) {
        validateManifest(manifest, handlers);
        Snapshot current = snapshot.get();
        if (current.nodeActions().containsKey(manifest.nodeId()))
            throw new IllegalStateException("Node already registered: " + manifest.nodeId());
        for (NodeManifest.Entry entry : manifest.entries()) {
            if (current.entries().containsKey(entry.action())) {
                throw new IllegalStateException("Entry already registered: " + entry.action());
            }
        }

        authPolicies.register(manifest);

        Map<String, RegisteredEntry> nextEntries = new HashMap<>(current.entries());
        for (NodeManifest.Entry entry : manifest.entries()) {
            nextEntries.put(entry.action(), new RegisteredEntry(
                manifest.nodeId(), manifest.nodeType(), entry, handlers.get(entry.action())));
        }
        Map<UUID, List<String>> nextNodes = new HashMap<>(current.nodeActions());
        nextNodes.put(manifest.nodeId(), manifest.entries().stream().map(NodeManifest.Entry::action).toList());
        snapshot.set(new Snapshot(Map.copyOf(nextEntries), Map.copyOf(nextNodes)));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onNodeArchived(NodeArchivedEvent event) {
        unregister(event.nodeId());
    }

    public synchronized void unregister(UUID nodeId) {
        Snapshot current = snapshot.get();
        List<String> actions = current.nodeActions().get(nodeId);
        if (actions == null) return;
        authPolicies.unregister(nodeId);
        Map<String, RegisteredEntry> nextEntries = new HashMap<>(current.entries());
        actions.forEach(nextEntries::remove);
        Map<UUID, List<String>> nextNodes = new HashMap<>(current.nodeActions());
        nextNodes.remove(nodeId);
        snapshot.set(new Snapshot(Map.copyOf(nextEntries), Map.copyOf(nextNodes)));
    }

    public RegisteredEntry find(String action) {
        return snapshot.get().entries().get(action);
    }

    public int entryCount() {
        return snapshot.get().entries().size();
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
            if (entry == null || entry.action() == null || !ACTION_PATTERN.matcher(entry.action()).matches())
                throw new IllegalArgumentException("Invalid action identifier");
            if (!actions.add(entry.action())) throw new IllegalArgumentException("Duplicate action in manifest");
            if (entry.exposure() == null || entry.clientAuthentication() == null
                || entry.humanAuthentication() == null || entry.authorization() == null)
                throw new IllegalArgumentException("Entry exposure and security requirements are mandatory");
            assertSchema(entry.inputSchema(), "inputSchema");
            assertSchema(entry.outputSchema(), "outputSchema");
            if (!handlers.containsKey(entry.action()) || handlers.get(entry.action()) == null)
                throw new IllegalArgumentException("Missing handler for action: " + entry.action());
        }
        if (handlers.size() != actions.size() || !actions.containsAll(handlers.keySet()))
            throw new IllegalArgumentException("Handler keys must exactly match manifest actions");
    }

    private void assertSchema(JsonNode schema, String field) {
        if (schema == null || !schema.isObject()) throw new IllegalArgumentException(field + " must be a JSON object");
        try {
            schemas.getSchema(schema);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Invalid " + field + ": " + e.getMessage(), e);
        }
    }
}
