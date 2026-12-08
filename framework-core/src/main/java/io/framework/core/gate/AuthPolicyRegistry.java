package io.framework.core.gate;

import io.framework.api.node.NodeManifest;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Auth-owned projection of the shared Node Manifest. Gate owns routing metadata;
 * Auth owns this independent immutable index of authentication requirements.
 */
@Component
public class AuthPolicyRegistry {
    public record Policy(
        UUID nodeId,
        NodeManifest.Requirement clientAuthentication,
        NodeManifest.Requirement humanAuthentication,
        NodeManifest.Requirement authorization
    ) {}

    private record Snapshot(Map<String, Policy> policies, Map<UUID, List<String>> nodeActions) {}

    private final AtomicReference<Snapshot> snapshot =
        new AtomicReference<>(new Snapshot(Map.of(), Map.of()));

    public synchronized void register(NodeManifest manifest) {
        if (manifest == null || manifest.nodeId() == null || manifest.entries() == null || manifest.entries().isEmpty()) {
            throw new IllegalArgumentException("A valid Node Manifest is required for Auth policy registration");
        }
        Snapshot current = snapshot.get();
        if (current.nodeActions().containsKey(manifest.nodeId())) {
            throw new IllegalStateException("Auth policies already registered for Node: " + manifest.nodeId());
        }
        for (NodeManifest.Entry entry : manifest.entries()) {
            if (entry == null || entry.action() == null
                || entry.clientAuthentication() == null
                || entry.humanAuthentication() == null
                || entry.authorization() == null) {
                throw new IllegalArgumentException("Manifest entry has incomplete Auth requirements");
            }
            if (current.policies().containsKey(entry.action())) {
                throw new IllegalStateException("Auth policy already registered for action: " + entry.action());
            }
        }

        Map<String, Policy> policies = new HashMap<>(current.policies());
        for (NodeManifest.Entry entry : manifest.entries()) {
            policies.put(entry.action(), new Policy(manifest.nodeId(),
                entry.clientAuthentication(), entry.humanAuthentication(), entry.authorization()));
        }
        Map<UUID, List<String>> nodeActions = new HashMap<>(current.nodeActions());
        nodeActions.put(manifest.nodeId(), manifest.entries().stream().map(NodeManifest.Entry::action).toList());
        snapshot.set(new Snapshot(Map.copyOf(policies), Map.copyOf(nodeActions)));
    }

    public synchronized void unregister(UUID nodeId) {
        Snapshot current = snapshot.get();
        List<String> actions = current.nodeActions().get(nodeId);
        if (actions == null) return;
        Map<String, Policy> policies = new HashMap<>(current.policies());
        actions.forEach(policies::remove);
        Map<UUID, List<String>> nodeActions = new HashMap<>(current.nodeActions());
        nodeActions.remove(nodeId);
        snapshot.set(new Snapshot(Map.copyOf(policies), Map.copyOf(nodeActions)));
    }

    public Policy find(String action) {
        return snapshot.get().policies().get(action);
    }

    public int policyCount() {
        return snapshot.get().policies().size();
    }
}
