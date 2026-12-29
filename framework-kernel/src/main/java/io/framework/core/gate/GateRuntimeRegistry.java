package io.framework.core.gate;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

/** Single publication boundary for Gate routing and Auth policy projections. */
@Component
public final class GateRuntimeRegistry {

    private record Snapshot(
            Map<String, GateRegistry.RegisteredEntry> entries,
            Map<String, AuthPolicyRegistry.Policy> policies,
            Map<UUID, List<String>> nodeActions) {}

    private static final class NodeRuntime {

        private int inFlight;

        private boolean draining;
    }

    private final AtomicReference<Snapshot> snapshot =
            new AtomicReference<>(new Snapshot(Map.of(), Map.of(), Map.of()));

    private final Map<UUID, NodeRuntime> nodeRuntimes = new HashMap<>();

    public synchronized void publish(
            UUID nodeId,
            List<String> actions,
            Map<String, GateRegistry.RegisteredEntry> entries,
            Map<String, AuthPolicyRegistry.Policy> policies) {
        publishBatch(Map.of(nodeId, List.copyOf(actions)), entries, policies);
    }

    /** Publishes every Node contributed by one plugin through one snapshot swap. */
    public synchronized void publishBatch(
            Map<UUID, List<String>> nodeActions,
            Map<String, GateRegistry.RegisteredEntry> entries,
            Map<String, AuthPolicyRegistry.Policy> policies) {
        requireBatchProjections(nodeActions, entries, policies);
        java.util.Set<String> batchActions = new java.util.HashSet<>();
        for (var node : nodeActions.entrySet()) {
            UUID nodeId = node.getKey();
            List<String> actions = node.getValue();
            if (nodeId == null || actions == null || actions.isEmpty())
                throw new IllegalArgumentException("Each Node must contribute non-empty actions");
            int previousActionCount = batchActions.size();
            batchActions.addAll(actions);
            if (batchActions.size() != previousActionCount + actions.size())
                throw new IllegalArgumentException("Duplicate action across Node registrations");
            if (snapshot.get().nodeActions().containsKey(nodeId)
                    || nodeRuntimes.containsKey(nodeId))
                throw new IllegalStateException("Node already registered or draining: " + nodeId);
            for (String action : actions) {
                if (action == null || !entries.containsKey(action) || !policies.containsKey(action))
                    throw new IllegalArgumentException(
                            "Node actions must exactly match Gate and Auth projections");
                if (!nodeId.equals(entries.get(action).nodeId())
                        || !nodeId.equals(policies.get(action).nodeId()))
                    throw new IllegalArgumentException(
                            "Gate and Auth entry ownership must match the publishing Node");
            }
        }
        if (!batchActions.equals(entries.keySet()))
            throw new IllegalArgumentException(
                    "Batch Node actions must exactly match Gate and Auth projections");
        Snapshot current = snapshot.get();
        for (String action : batchActions) {
            if (current.entries().containsKey(action) || current.policies().containsKey(action))
                throw new IllegalStateException("Runtime entry already registered: " + action);
        }
        Map<String, GateRegistry.RegisteredEntry> nextEntries = new HashMap<>(current.entries());
        nextEntries.putAll(entries);
        Map<String, AuthPolicyRegistry.Policy> nextPolicies = new HashMap<>(current.policies());
        nextPolicies.putAll(policies);
        Map<UUID, List<String>> nextNodes = new HashMap<>(current.nodeActions());
        nodeActions.forEach(
                (nodeId, actions) -> {
                    nextNodes.put(nodeId, List.copyOf(actions));
                    nodeRuntimes.put(nodeId, new NodeRuntime());
                });
        snapshot.set(
                new Snapshot(
                        Map.copyOf(nextEntries), Map.copyOf(nextPolicies), Map.copyOf(nextNodes)));
    }

    /** Removes new-call visibility and marks the Node as draining atomically. */
    public synchronized void unregister(UUID nodeId) {
        unregisterBatch(List.of(nodeId));
    }

    /** Revokes every Node contributed by a plugin through one snapshot swap. */
    public synchronized void unregisterBatch(List<UUID> nodeIds) {
        if (nodeIds == null
                || nodeIds.isEmpty()
                || nodeIds.stream().anyMatch(java.util.Objects::isNull))
            throw new IllegalArgumentException("A non-empty Node ID collection is required");
        java.util.Set<UUID> uniqueNodeIds = new java.util.HashSet<>(nodeIds);
        if (uniqueNodeIds.size() != nodeIds.size())
            throw new IllegalArgumentException("Duplicate Node IDs are not allowed");
        Snapshot current = snapshot.get();
        Map<String, GateRegistry.RegisteredEntry> nextEntries = new HashMap<>(current.entries());
        Map<String, AuthPolicyRegistry.Policy> nextPolicies = new HashMap<>(current.policies());
        Map<UUID, List<String>> nextNodes = new HashMap<>(current.nodeActions());
        for (UUID nodeId : uniqueNodeIds) {
            List<String> actions = current.nodeActions().get(nodeId);
            if (actions == null) continue;
            NodeRuntime runtime = nodeRuntimes.get(nodeId);
            if (runtime == null)
                throw new IllegalStateException("Registered Node has no runtime lifecycle state");
            runtime.draining = true;
            actions.forEach(
                    action -> {
                        nextEntries.remove(action);
                        nextPolicies.remove(action);
                    });
            nextNodes.remove(nodeId);
        }
        if (!nextNodes.equals(current.nodeActions())) {
            snapshot.set(
                    new Snapshot(
                            Map.copyOf(nextEntries),
                            Map.copyOf(nextPolicies),
                            Map.copyOf(nextNodes)));
        }
        uniqueNodeIds.forEach(
                nodeId -> {
                    NodeRuntime runtime = nodeRuntimes.get(nodeId);
                    if (runtime != null) removeDrainedRuntime(nodeId, runtime);
                });
    }

    public synchronized InvocationLease acquire(String action) {
        GateRegistry.RegisteredEntry entry = snapshot.get().entries().get(action);
        if (entry == null) return null;
        NodeRuntime runtime = nodeRuntimes.get(entry.nodeId());
        if (runtime == null || runtime.draining) return null;
        runtime.inFlight++;
        return new InvocationLease(this, entry);
    }

    /**
     * Waits until all calls admitted before unregister have exited. Returns false on timeout;
     * callers must not stop or close the provider then.
     */
    public synchronized boolean awaitDrained(UUID nodeId, Duration timeout)
            throws InterruptedException {
        if (nodeId == null || timeout == null || timeout.isNegative())
            throw new IllegalArgumentException(
                    "Node ID and non-negative drain timeout are required");
        NodeRuntime runtime = nodeRuntimes.get(nodeId);
        if (runtime == null) return true;
        if (!runtime.draining)
            throw new IllegalStateException("Node must be unregistered before awaiting drain");
        long remaining = timeout.toNanos();
        while (runtime.inFlight > 0 && remaining > 0) {
            long started = System.nanoTime();
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
            remaining -= System.nanoTime() - started;
        }
        if (runtime.inFlight != 0) return false;
        nodeRuntimes.remove(nodeId, runtime);
        return true;
    }

    private synchronized void release(UUID nodeId) {
        NodeRuntime runtime = nodeRuntimes.get(nodeId);
        if (runtime == null || runtime.inFlight <= 0)
            throw new IllegalStateException("Gate invocation lease accounting is inconsistent");
        runtime.inFlight--;
        removeDrainedRuntime(nodeId, runtime);
        notifyAll();
    }

    private void removeDrainedRuntime(UUID nodeId, NodeRuntime runtime) {
        if (runtime.draining && runtime.inFlight == 0) {
            nodeRuntimes.remove(nodeId, runtime);
            notifyAll();
        }
    }

    public GateRegistry.RegisteredEntry findEntry(String action) {
        return snapshot.get().entries().get(action);
    }

    public List<GateRegistry.RegisteredEntry> entries() {
        return snapshot.get().entries().values().stream().toList();
    }

    public AuthPolicyRegistry.Policy findPolicy(String action) {
        return snapshot.get().policies().get(action);
    }

    public int entryCount() {
        return snapshot.get().entries().size();
    }

    public int policyCount() {
        return snapshot.get().policies().size();
    }

    public static final class InvocationLease implements AutoCloseable {

        private final GateRuntimeRegistry owner;

        private final GateRegistry.RegisteredEntry entry;

        private final AtomicBoolean closed = new AtomicBoolean();

        private InvocationLease(GateRuntimeRegistry owner, GateRegistry.RegisteredEntry entry) {
            this.owner = owner;
            this.entry = entry;
        }

        public GateRegistry.RegisteredEntry entry() {
            return entry;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) owner.release(entry.nodeId());
        }
    }

    private void requireBatchProjections(
            Map<UUID, List<String>> nodeActions,
            Map<String, GateRegistry.RegisteredEntry> entries,
            Map<String, AuthPolicyRegistry.Policy> policies) {
        if (nodeActions == null
                || nodeActions.isEmpty()
                || entries == null
                || entries.isEmpty()
                || policies == null
                || !entries.keySet().equals(policies.keySet()))
            throw new IllegalArgumentException(
                    "A non-empty batch must contain matching Gate and Auth projections");
    }
}
