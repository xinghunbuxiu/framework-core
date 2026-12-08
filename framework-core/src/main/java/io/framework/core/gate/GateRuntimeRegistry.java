package io.framework.core.gate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/** Single publication boundary for Gate routing and Auth policy projections. */
@Component
public final class GateRuntimeRegistry {
    private record Snapshot(Map<String, GateRegistry.RegisteredEntry> entries,
                            Map<String, AuthPolicyRegistry.Policy> policies,
                            Map<UUID, List<String>> nodeActions) {}

    private final AtomicReference<Snapshot> snapshot =
        new AtomicReference<>(new Snapshot(Map.of(), Map.of(), Map.of()));

    public synchronized void publish(UUID nodeId, List<String> actions,
        Map<String, GateRegistry.RegisteredEntry> entries,
        Map<String, AuthPolicyRegistry.Policy> policies) {
        if (nodeId == null || actions == null || actions.isEmpty() || entries == null || policies == null
            || entries.size() != actions.size() || policies.size() != actions.size()
            || !entries.keySet().equals(policies.keySet())
            || !entries.keySet().equals(java.util.Set.copyOf(actions)))
            throw new IllegalArgumentException("Gate and Auth projections must describe the same non-empty Node entries");
        Snapshot current = snapshot.get();
        if (current.nodeActions().containsKey(nodeId))
            throw new IllegalStateException("Node already registered: " + nodeId);
        for (String action : actions) {
            if (current.entries().containsKey(action) || current.policies().containsKey(action))
                throw new IllegalStateException("Runtime entry already registered: " + action);
            if (!nodeId.equals(entries.get(action).nodeId()) || !nodeId.equals(policies.get(action).nodeId()))
                throw new IllegalArgumentException("Gate and Auth entry ownership must match the publishing Node");
        }
        Map<String, GateRegistry.RegisteredEntry> nextEntries = new HashMap<>(current.entries());
        nextEntries.putAll(entries);
        Map<String, AuthPolicyRegistry.Policy> nextPolicies = new HashMap<>(current.policies());
        nextPolicies.putAll(policies);
        Map<UUID, List<String>> nextNodes = new HashMap<>(current.nodeActions());
        nextNodes.put(nodeId, List.copyOf(actions));
        snapshot.set(new Snapshot(Map.copyOf(nextEntries), Map.copyOf(nextPolicies), Map.copyOf(nextNodes)));
    }

    public synchronized void unregister(UUID nodeId) {
        Snapshot current = snapshot.get();
        List<String> actions = current.nodeActions().get(nodeId);
        if (actions == null) return;
        Map<String, GateRegistry.RegisteredEntry> nextEntries = new HashMap<>(current.entries());
        Map<String, AuthPolicyRegistry.Policy> nextPolicies = new HashMap<>(current.policies());
        actions.forEach(action -> { nextEntries.remove(action); nextPolicies.remove(action); });
        Map<UUID, List<String>> nextNodes = new HashMap<>(current.nodeActions());
        nextNodes.remove(nodeId);
        snapshot.set(new Snapshot(Map.copyOf(nextEntries), Map.copyOf(nextPolicies), Map.copyOf(nextNodes)));
    }

    public GateRegistry.RegisteredEntry findEntry(String action) { return snapshot.get().entries().get(action); }
    public AuthPolicyRegistry.Policy findPolicy(String action) { return snapshot.get().policies().get(action); }
    public int entryCount() { return snapshot.get().entries().size(); }
    public int policyCount() { return snapshot.get().policies().size(); }
}