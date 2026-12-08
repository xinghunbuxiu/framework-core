package io.framework.core.plugin;

import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.core.gate.GateRegistry;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Coordinates durable installation state and in-process plugin runtime state.
 * Database transactions remain inside the focused lifecycle services; provider
 * start/stop and Gate publication are never executed inside a database transaction.
 */
@Service
public class PluginRuntimeCoordinator {
    private final Duration failureDrainTimeout;
    private final PluginInstallationService installations;
    private final PluginNodeProvisioningService provisioning;
    private final PluginNodeLifecycleService nodeLifecycle;
    private final GateRegistry gate;
    private final Map<String, RuntimeHandle> activeRuntimes = new ConcurrentHashMap<>();
    private final Map<String, RuntimeHandle> pendingCleanup = new ConcurrentHashMap<>();

    public PluginRuntimeCoordinator(PluginInstallationService installations,
                                    PluginNodeProvisioningService provisioning,
                                    PluginNodeLifecycleService nodeLifecycle,
                                    GateRegistry gate,
                                    @Value("${framework.plugin.runtime.failure-drain-timeout:PT30S}")
                                    Duration failureDrainTimeout) {
        if (failureDrainTimeout == null || failureDrainTimeout.isNegative())
            throw new IllegalArgumentException("Plugin failure drain timeout must be non-negative");
        this.failureDrainTimeout = failureDrainTimeout;
        this.installations = installations;
        this.provisioning = provisioning;
        this.nodeLifecycle = nodeLifecycle;
        this.gate = gate;
    }

    /**
     * Installs one scanned plugin. The caller owns and must close the scanned set.
     * The stored content-addressed artifact, not the temporary staged JAR, is loaded.
     */
    public synchronized InstallationResult install(
        PluginArtifactPipeline.ScannedPluginSet scannedSet,
        PluginArtifact scannedArtifact,
        PluginContext context
    ) {
        if (scannedSet == null || scannedArtifact == null || context == null)
            throw new IllegalArgumentException("Scanned plugin set, artifact and context are required");

        var manifest = scannedArtifact.manifest();
        String pluginId = manifest.pluginId();
        if (activeRuntimes.containsKey(pluginId) || pendingCleanup.containsKey(pluginId))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin already has an in-process runtime: " + pluginId);

        PluginArtifact storedArtifact = null;
        PluginInstallationService.Installation installation = null;
        LoadedPlugin loaded = null;
        List<UUID> nodeIds = new ArrayList<>();
        boolean nodesActivated = false;
        boolean gatePublished = false;

        try {
            storedArtifact = scannedSet.persist(scannedArtifact);
            installation = installations.registerStaged(pluginId, manifest.pluginVersion(),
                storedArtifact.sha256(), storedArtifact.sha256() + ".jar");

            List<PluginNodeProvisioningService.ProvisionedNode> provisionedNodes =
                provisioning.provisionAll(pluginId, manifest.nodeContributions());
            Map<String, UUID> provisionedIds = new java.util.LinkedHashMap<>();
            for (var provisioned : provisionedNodes) {
                if (!"PENDING".equals(provisioned.status()))
                    throw new PluginInstallationService.PluginInstallationConflictException(
                        "New installation requires PENDING contributed Nodes; "
                            + provisioned.contributionKey() + " is " + provisioned.status());
                provisionedIds.put(provisioned.contributionKey(), provisioned.nodeId());
                nodeIds.add(provisioned.nodeId());
            }

            installation = installations.transition(pluginId, "PROVISIONED", installation.revision());

            loaded = scannedSet.loadStored(storedArtifact, context);
            loaded.start(context);

            installation = installations.transition(pluginId, "STARTED", installation.revision());

            nodeLifecycle.activatePending(pluginId, nodeIds);
            nodesActivated = true;

            installation = installations.transition(pluginId, "ACTIVE", installation.revision());

            List<GateRegistry.NodeRegistration> registrations = new ArrayList<>();
            for (var descriptor : manifest.nodeContributions()) {
                NodeContribution contribution = loaded.contributions().get(descriptor.contributionKey());
                if (contribution == null)
                    throw new PluginLoadException(
                        "Loaded provider is missing contribution " + descriptor.contributionKey());
                UUID nodeId = provisionedIds.get(descriptor.contributionKey());
                NodeManifest nodeManifest = new NodeManifest(
                    "1", nodeId, descriptor.nodeType(), descriptor.entries());
                registrations.add(new GateRegistry.NodeRegistration(nodeManifest, contribution.handlers()));
            }

            gate.registerBatch(registrations);
            gatePublished = true;
            RuntimeHandle handle = new RuntimeHandle(loaded, List.copyOf(nodeIds), context, null);
            RuntimeHandle previous = activeRuntimes.putIfAbsent(pluginId, handle);
            if (previous != null)
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin runtime was concurrently installed: " + pluginId);
            return new InstallationResult(pluginId, manifest.pluginVersion(),
                storedArtifact.sha256(), List.copyOf(nodeIds), installation.revision());
        } catch (RuntimeException | LinkageError failure) {
            compensate(pluginId, installation, loaded, nodeIds, nodesActivated, gatePublished, failure);
            throw failure;
        }
    }

    /**
     * Disables an active plugin. A false result means calls are still draining;
     * the runtime handle remains retained and retryPendingCleanup must be called.
     */
    public synchronized boolean disable(String pluginId) {
        var current = installations.findRequired(pluginId);
        if (!"ACTIVE".equals(current.status()))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Only an ACTIVE plugin can be disabled: " + current.status());
        RuntimeHandle handle = activeRuntimes.get(pluginId);
        if (handle == null)
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin runtime is not loaded; runtime recovery is required before disable");

        installations.transition(pluginId, "DISABLING", current.revision());
        activeRuntimes.remove(pluginId, handle);
        pendingCleanup.put(pluginId, handle.withOperation(CleanupOperation.DISABLE));
        return retryPendingCleanup(pluginId);
    }

    /**
     * Retries cleanup retained after a failed install, disable, or uninstall.
     * The provider is never stopped or unloaded before every admitted call drains.
     */
    public synchronized boolean retryPendingCleanup(String pluginId) {
        RuntimeHandle handle = pendingCleanup.get(pluginId);
        if (handle == null) return false;
        gate.unregisterBatch(handle.nodeIds());
        if (!awaitAllDrained(handle.nodeIds())) return false;

        if (handle.operation() == CleanupOperation.UNINSTALL) {
            nodeLifecycle.archiveBoundNodes(pluginId);
        } else {
            nodeLifecycle.ensureDisabled(pluginId, handle.nodeIds());
        }

        try {
            handle.loaded().close();
        } catch (RuntimeException closeFailure) {
            if (handle.operation() == CleanupOperation.DISABLE) {
                failCurrentInstallation(pluginId, "PLUGIN_STOP_FAILED", closeFailure);
            }
            pendingCleanup.remove(pluginId, handle);
            throw closeFailure;
        }

        if (handle.operation() == CleanupOperation.DISABLE) {
            var current = installations.findRequired(pluginId);
            installations.transition(pluginId, "DISABLED", current.revision());
        }
        pendingCleanup.remove(pluginId, handle);
        return true;
    }

    /**
     * Uninstalls a plugin without deleting its Nodes. Bound Nodes are archived
     * and bindings released; the installation record remains as an audit record.
     */
    public synchronized boolean uninstall(String pluginId) {
        var current = installations.findRequired(pluginId);
        if ("ACTIVE".equals(current.status()) && activeRuntimes.containsKey(pluginId)) {
            if (!disable(pluginId)) return false;
            current = installations.findRequired(pluginId);
        } else if (pendingCleanup.containsKey(pluginId)) {
            if (!retryPendingCleanup(pluginId)) return false;
            current = installations.findRequired(pluginId);
        }

        if (!"UNINSTALLING".equals(current.status())) {
            current = installations.transition(pluginId, "UNINSTALLING", current.revision());
        }
        nodeLifecycle.archiveBoundNodes(pluginId);
        return true;
    }

    private boolean awaitAllDrained(List<UUID> nodeIds) {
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

    private void failCurrentInstallation(String pluginId, String failureCode, RuntimeException original) {
        try {
            var current = installations.findRequired(pluginId);
            if (!"FAILED".equals(current.status()) && !"UNINSTALLING".equals(current.status())) {
                installations.fail(pluginId, failureCode, current.revision());
            }
        } catch (RuntimeException persistenceFailure) {
            original.addSuppressed(persistenceFailure);
        }
    }

    private void compensate(String pluginId,
                            PluginInstallationService.Installation installation,
                            LoadedPlugin loaded,
                            List<UUID> nodeIds,
                            boolean nodesActivated,
                            boolean gatePublished,
                            Throwable originalFailure) {
        boolean drained = true;
        if (gatePublished) {
            try {
                gate.unregisterBatch(nodeIds);
            } catch (RuntimeException revokeFailure) {
                originalFailure.addSuppressed(revokeFailure);
                drained = false;
            }
        }

        if (gatePublished && drained) {
            drained = awaitAllDrained(nodeIds);
            if (!drained && Thread.currentThread().isInterrupted()) {
                originalFailure.addSuppressed(
                    new InterruptedException("Interrupted while draining plugin invocations"));
            }
        }

        if (drained && nodesActivated) {
            try {
                nodeLifecycle.disableActive(pluginId, nodeIds);
            } catch (RuntimeException lifecycleFailure) {
                originalFailure.addSuppressed(lifecycleFailure);
            }
        }

        if (loaded != null) {
            if (!drained) {
                pendingCleanup.put(pluginId, new RuntimeHandle(loaded, List.copyOf(nodeIds), null, CleanupOperation.FAILED_INSTALL));
            } else {
                try {
                    loaded.close();
                } catch (RuntimeException closeFailure) {
                    originalFailure.addSuppressed(closeFailure);
                }
            }
        }

        if (installation != null) {
            try {
                var current = installations.findRequired(pluginId);
                if (!"FAILED".equals(current.status()) && !"UNINSTALLING".equals(current.status())) {
                    installations.fail(pluginId, "PLUGIN_INSTALL_FAILED", current.revision());
                }
            } catch (RuntimeException persistenceFailure) {
                originalFailure.addSuppressed(persistenceFailure);
            }
        }
    }

    public record InstallationResult(String pluginId, String pluginVersion,
                                      String artifactSha256, List<UUID> nodeIds,
                                      long installationRevision) {}

    private enum CleanupOperation { FAILED_INSTALL, DISABLE, UNINSTALL }

    private record RuntimeHandle(LoadedPlugin loaded, List<UUID> nodeIds,
                                 PluginContext context, CleanupOperation operation) {
        RuntimeHandle withOperation(CleanupOperation nextOperation) {
            return new RuntimeHandle(loaded, nodeIds, context, nextOperation);
        }
    }
}
