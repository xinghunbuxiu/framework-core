package io.framework.core.plugin;

import io.framework.core.gate.GateRegistry;
import io.framework.core.plugin.PluginRuntimeCoordinator.CleanupOperation;
import io.framework.core.plugin.PluginRuntimeCoordinator.LifecycleResult;
import io.framework.core.plugin.PluginRuntimeCoordinator.RuntimeHandle;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Drains and releases plugin runtimes under the coordinator lock. Shared runtime maps retain failed
 * cleanup handles for retry; database state changes only after successful release.
 */
final class PluginRuntimeCleanup {

    PluginRuntimeCleanup(
            Duration failureDrainTimeout,
            PluginInstallationService installations,
            PluginNodeLifecycleService nodeLifecycle,
            GateRegistry gate,
            PluginServiceLifecycle exclusiveHostStores,
            Map<String, RuntimeHandle> activeRuntimes,
            Map<String, RuntimeHandle> pendingCleanup) {
        this.failureDrainTimeout = failureDrainTimeout;
        this.installations = installations;
        this.nodeLifecycle = nodeLifecycle;
        this.gate = gate;
        this.exclusiveHostStores = exclusiveHostStores;
        this.activeRuntimes = activeRuntimes;
        this.pendingCleanup = pendingCleanup;
    }

    private final Duration failureDrainTimeout;

    private final PluginInstallationService installations;

    private final PluginNodeLifecycleService nodeLifecycle;

    private final GateRegistry gate;

    private final PluginServiceLifecycle exclusiveHostStores;

    private final Map<String, RuntimeHandle> activeRuntimes;

    private final Map<String, RuntimeHandle> pendingCleanup;

    LifecycleResult finishPendingCleanup(String pluginId, RuntimeHandle handle) {
        exclusiveHostStores.quiesceForOwner(pluginId);
        gate.unregisterBatch(handle.nodeIds());
        handle.loaded().quiesce();
        if (!awaitAllDrained(handle.nodeIds()))
            return LifecycleResult.pending(installations.findRequired(pluginId));
        try {
            if (!handle.loaded().awaitStopped(failureDrainTimeout))
                return LifecycleResult.pending(installations.findRequired(pluginId));
            if (!exclusiveHostStores.awaitServicesDrained(pluginId, failureDrainTimeout))
                return LifecycleResult.pending(installations.findRequired(pluginId));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return LifecycleResult.pending(installations.findRequired(pluginId));
        }
        exclusiveHostStores.unregisterForOwner(pluginId);
        if (handle.disableNodes() && !handle.nodeIds().isEmpty())
            nodeLifecycle.ensureDisabled(pluginId, handle.nodeIds());
        try {
            handle.loaded().close();
        } catch (RuntimeException closeFailure) {
            // Retain the handle so cleanup remains retryable; do not mark DISABLED/FAILED here.
            throw closeFailure;
        }
        if (handle.operation() == CleanupOperation.DISABLE) {
            var current = installations.findRequired(pluginId);
            installations.transition(
                    pluginId, PluginInstallationStatus.DISABLED.code(), current.revision());
        }
        pendingCleanup.remove(pluginId, handle);
        return LifecycleResult.completed(installations.findRequired(pluginId));
    }

    void compensateEnable(
            String pluginId,
            LoadedPlugin loaded,
            List<UUID> nodeIds,
            boolean nodesActivated,
            boolean gatePublished,
            boolean startedTransitioned,
            Throwable originalFailure) {
        cleanupFailedRuntime(pluginId, loaded, nodeIds, nodesActivated, originalFailure);
        if (startedTransitioned) {
            failCurrentInstallation(pluginId, "PLUGIN_ENABLE_FAILED", originalFailure);
        }
    }

    boolean awaitAllDrained(List<UUID> nodeIds) {
        long timeoutNanos = failureDrainTimeout.toNanos();
        long deadline = System.nanoTime() + timeoutNanos;
        for (UUID nodeId : nodeIds) {
            long remaining = Math.max(0L, deadline - System.nanoTime());
            try {
                if (!gate.awaitDrained(nodeId, Duration.ofNanos(remaining))) return false;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    void failCurrentInstallation(String pluginId, String failureCode, Throwable original) {
        try {
            var current = installations.findRequired(pluginId);
            if (!PluginInstallationStatus.FAILED.matches(current.status())
                    && !PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
                installations.fail(pluginId, failureCode, current.revision());
            }
        } catch (RuntimeException persistenceFailure) {
            original.addSuppressed(persistenceFailure);
        }
    }

    void compensate(
            String pluginId,
            PluginInstallationService.Installation installation,
            LoadedPlugin loaded,
            List<UUID> nodeIds,
            boolean nodesActivated,
            boolean gatePublished,
            Throwable originalFailure) {
        cleanupFailedRuntime(pluginId, loaded, nodeIds, nodesActivated, originalFailure);
        if (installation != null) {
            try {
                var current = installations.findRequired(pluginId);
                if (!PluginInstallationStatus.FAILED.matches(current.status())
                        && !PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
                    installations.fail(pluginId, "PLUGIN_INSTALL_FAILED", current.revision());
                }
            } catch (RuntimeException persistenceFailure) {
                originalFailure.addSuppressed(persistenceFailure);
            }
        }
    }

    void cleanupFailedRuntime(
            String pluginId,
            LoadedPlugin loaded,
            List<UUID> nodeIds,
            boolean disableNodes,
            Throwable originalFailure) {
        if (loaded == null) return;
        RuntimeHandle handle =
                new RuntimeHandle(
                        loaded,
                        List.copyOf(nodeIds),
                        CleanupOperation.FAILED_INSTALL,
                        disableNodes);
        // Retain first: a failing hook, drain, or provider stop must remain retryable.
        pendingCleanup.put(pluginId, handle);
        try {
            finishPendingCleanup(pluginId, handle);
        } catch (RuntimeException cleanup) {
            originalFailure.addSuppressed(cleanup);
        }
    }

    /**
     * Gracefully releases in-process plugin runtimes during application shutdown. ACTIVE
     * installation and Node records remain ACTIVE so the next process can recover them from their
     * verified durable artifacts.
     */
    void shutdown() {
        RuntimeException failure = null;
        for (var entry : List.copyOf(activeRuntimes.entrySet())) {
            String pluginId = entry.getKey();
            RuntimeHandle handle = entry.getValue();
            try {
                gate.unregisterBatch(handle.nodeIds());
            } catch (RuntimeException revokeFailure) {
                failure =
                        appendFailure(
                                failure,
                                "Cannot revoke plugin Gate entries: " + pluginId,
                                revokeFailure);
                continue;
            }
            if (!awaitAllDrained(handle.nodeIds())) {
                failure =
                        appendFailure(
                                failure,
                                "Plugin invocations did not drain before shutdown: " + pluginId,
                                new IllegalStateException(
                                        "Invocation drain timeout or interruption"));
                continue;
            }
            try {
                exclusiveHostStores.quiesceForOwner(pluginId);
                handle.loaded().quiesce();
                if (!handle.loaded().awaitStopped(failureDrainTimeout))
                    throw new IllegalStateException("Plugin background work did not drain");
                if (!exclusiveHostStores.awaitServicesDrained(pluginId, failureDrainTimeout))
                    throw new IllegalStateException("Plugin service calls did not drain");
                exclusiveHostStores.unregisterForOwner(pluginId);
                handle.loaded().close();
                activeRuntimes.remove(pluginId, handle);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                failure =
                        appendFailure(
                                failure,
                                "Interrupted stopping plugin: " + pluginId,
                                new IllegalStateException(interrupted));
            } catch (RuntimeException closeFailure) {
                failure =
                        appendFailure(
                                failure, "Cannot close plugin runtime: " + pluginId, closeFailure);
            }
        }
        for (var entry : List.copyOf(pendingCleanup.entrySet())) {
            String pluginId = entry.getKey();
            RuntimeHandle handle = entry.getValue();
            try {
                if (!finishPendingCleanup(pluginId, handle).completed())
                    throw new IllegalStateException("Pending plugin work did not drain");
            } catch (RuntimeException cleanup) {
                failure =
                        appendFailure(failure, "Cannot clean pending plugin: " + pluginId, cleanup);
            }
        }
        if (failure != null) throw failure;
    }

    RuntimeException appendFailure(
            RuntimeException aggregate, String message, RuntimeException cause) {
        RuntimeException next = new IllegalStateException(message, cause);
        if (aggregate == null) return next;
        aggregate.addSuppressed(next);
        return aggregate;
    }
}
