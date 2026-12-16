package io.framework.core.plugin;

import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import io.framework.core.node.NodeStatus;
import io.framework.core.gate.GateRegistry;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Coordinates durable installation state and in-process plugin runtime state.
 * Database transactions remain inside the focused lifecycle services; provider
 * start/stop and Gate publication are never executed inside a database transaction.
 */
@Service
public class PluginRuntimeCoordinator {
    private static final System.Logger LOGGER = System.getLogger(PluginRuntimeCoordinator.class.getName());
    private final Duration failureDrainTimeout;
    private final PluginInstallationService installations;
    private final PluginNodeProvisioningService provisioning;
    private final PluginNodeLifecycleService nodeLifecycle;
    private final GateRegistry gate;
    private final PluginServiceAccessService serviceAccess;
    private final Map<String, RuntimeHandle> activeRuntimes = new ConcurrentHashMap<>();
    private final Map<String, RuntimeHandle> pendingCleanup = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> lifecycleLocks = new ConcurrentHashMap<>();

    public PluginRuntimeCoordinator(PluginInstallationService installations,
                                    PluginNodeProvisioningService provisioning,
                                    PluginNodeLifecycleService nodeLifecycle,
                                    GateRegistry gate,
                                    PluginServiceAccessService serviceAccess,
                                    @Value("${framework.plugin.runtime.failure-drain-timeout:PT30S}")
                                    Duration failureDrainTimeout) {
        if (failureDrainTimeout == null || failureDrainTimeout.isNegative())
            throw new IllegalArgumentException("Plugin failure drain timeout must be non-negative");
        this.failureDrainTimeout = failureDrainTimeout;
        this.installations = installations;
        this.provisioning = provisioning;
        this.nodeLifecycle = nodeLifecycle;
        this.gate = gate;
        this.serviceAccess = serviceAccess;
    }

    /**
     * Installs one scanned plugin. The caller owns and must close the scanned set.
     * The stored content-addressed artifact, not the temporary staged JAR, is loaded.
     */
    public InstallationResult install(
        PluginArtifactPipeline.ScannedPluginSet scannedSet,
        PluginArtifact scannedArtifact,
        PluginContext context
    ) {
        if (scannedSet == null || scannedArtifact == null || context == null)
            throw new IllegalArgumentException("Scanned plugin set, artifact and context are required");
        String pluginId = scannedArtifact.manifest().pluginId();
        return withPluginLock(pluginId, () -> installLocked(scannedSet, scannedArtifact, context));
    }

    private InstallationResult installLocked(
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
                if (!NodeStatus.PENDING.matches(provisioned.status()))
                    throw new PluginInstallationService.PluginInstallationConflictException(
                        "New installation requires PENDING contributed Nodes; "
                            + provisioned.contributionKey() + " is " + provisioned.status());
                provisionedIds.put(provisioned.contributionKey(), provisioned.nodeId());
                nodeIds.add(provisioned.nodeId());
            }

            installation = installations.transition(pluginId, PluginInstallationStatus.PROVISIONED.code(), installation.revision());

            PluginContext boundContext = new ManifestBoundPluginContext(pluginId, context, manifest, serviceAccess);
            loaded = scannedSet.loadStored(storedArtifact, boundContext);
            loaded.start(boundContext);

            installation = installations.transition(pluginId, PluginInstallationStatus.STARTED.code(), installation.revision());

            nodeLifecycle.activatePending(pluginId, nodeIds);
            nodesActivated = true;

            installation = installations.transition(pluginId, PluginInstallationStatus.ACTIVE.code(), installation.revision());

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
            RuntimeHandle handle = new RuntimeHandle(loaded, List.copyOf(nodeIds), manifest, null);
            RuntimeHandle previous = activeRuntimes.putIfAbsent(pluginId, handle);
            if (previous != null)
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin runtime was concurrently installed: " + pluginId);
            return new InstallationResult(pluginId, manifest.pluginVersion(),
                storedArtifact.sha256(), List.copyOf(nodeIds), installation.revision());
        } catch (RuntimeException | LinkageError failure) {
            compensate(pluginId, installation, loaded, nodeIds, nodesActivated, gatePublished, manifest, failure);
            throw failure;
        }
    }

    /**
     * Rebuilds an ACTIVE plugin runtime from a dependency-validated durable scan.
     * The artifact set was scanned together, so its declared dependency graph is trusted.
     */
    private synchronized InstallationResult recoverActive(
        String pluginId, PluginArtifactPipeline.StoredScannedPluginSet storedSet,
        PluginArtifact artifact, PluginContext context
    ) {
        var installation = installations.findRequired(pluginId);
        if (!PluginInstallationStatus.ACTIVE.matches(installation.status()))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Only ACTIVE installations can be recovered: " + installation.status());
        if (activeRuntimes.containsKey(pluginId) || pendingCleanup.containsKey(pluginId))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin already has an in-process runtime: " + pluginId);

        List<PluginNodeProvisioningService.BoundNode> boundNodes =
            provisioning.findBoundNodes(pluginId);
        Map<String, PluginNodeProvisioningService.BoundNode> boundByKey = new java.util.LinkedHashMap<>();
        for (var node : boundNodes) {
            if (boundByKey.putIfAbsent(node.contributionKey(), node) != null)
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Duplicate persisted Node contribution binding: " + node.contributionKey());
            if (!NodeStatus.ACTIVE.matches(node.status()))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Persisted plugin Node must be ACTIVE during recovery: " + node.contributionKey());
        }

        LoadedPlugin loaded = null;
        List<UUID> nodeIds = boundNodes.stream()
            .map(PluginNodeProvisioningService.BoundNode::nodeId).toList();
        boolean gatePublished = false;
        try {
            if (!installation.artifactSha256().equals(artifact.sha256()))
                throw new PluginLoadException("Stored artifact digest does not match installation metadata");
            PluginContext boundContext = new ManifestBoundPluginContext(pluginId, context, artifact.manifest(), serviceAccess);
            loaded = storedSet.load(pluginId, boundContext);
            var manifest = artifact.manifest();

            Map<String, UUID> declared = new java.util.LinkedHashMap<>();
            for (var descriptor : manifest.nodeContributions()) {
                var bound = boundByKey.get(descriptor.contributionKey());
                if (bound == null || !bound.nodeType().equals(descriptor.nodeType()))
                    throw new PluginInstallationService.PluginInstallationConflictException(
                        "Persisted Node bindings do not match the stored plugin manifest");
                declared.put(descriptor.contributionKey(), bound.nodeId());
            }
            if (!declared.keySet().equals(boundByKey.keySet()) || nodeIds.isEmpty())
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Stored plugin manifest does not match the complete bound Node set");

            loaded.start(boundContext);
            List<GateRegistry.NodeRegistration> registrations = new ArrayList<>();
            for (var descriptor : manifest.nodeContributions()) {
                NodeContribution contribution = loaded.contributions().get(descriptor.contributionKey());
                if (contribution == null)
                    throw new PluginLoadException(
                        "Recovered provider is missing contribution " + descriptor.contributionKey());
                registrations.add(new GateRegistry.NodeRegistration(
                    new NodeManifest("1", declared.get(descriptor.contributionKey()),
                        descriptor.nodeType(), descriptor.entries()),
                    contribution.handlers()));
            }

            gate.registerBatch(registrations);
            gatePublished = true;
            RuntimeHandle previous = activeRuntimes.putIfAbsent(pluginId,
                new RuntimeHandle(loaded, List.copyOf(nodeIds), artifact.manifest(), null));
            if (previous != null)
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin runtime was concurrently recovered: " + pluginId);
            return new InstallationResult(pluginId, installation.pluginVersion(),
                installation.artifactSha256(), List.copyOf(nodeIds), installation.revision());
        } catch (RuntimeException | LinkageError failure) {
            boolean drained = true;
            if (gatePublished) {
                try {
                    gate.unregisterBatch(nodeIds);
                    drained = awaitAllDrained(nodeIds);
                } catch (RuntimeException revokeFailure) {
                    failure.addSuppressed(revokeFailure);
                    drained = false;
                }
            }
            if (drained) {
                try {
                    nodeLifecycle.ensureDisabled(pluginId, nodeIds);
                } catch (RuntimeException lifecycleFailure) {
                    failure.addSuppressed(lifecycleFailure);
                    drained = false;
                }
                if (loaded != null) {
                    try { loaded.close(); } catch (RuntimeException closeFailure) {
                        failure.addSuppressed(closeFailure);
                        pendingCleanup.put(pluginId, new RuntimeHandle(loaded, List.copyOf(nodeIds), artifact.manifest(),
                            CleanupOperation.FAILED_INSTALL));
                    }
                }
            } else if (loaded != null) {
                pendingCleanup.put(pluginId,
                    new RuntimeHandle(loaded, List.copyOf(nodeIds), artifact.manifest(), CleanupOperation.FAILED_INSTALL));
            }
            failCurrentInstallation(pluginId, "PLUGIN_RECOVERY_FAILED", failure);
            throw failure;
        }
    }

    /**
     * Recovers ACTIVE installations in the scanner's dependency order. Context
     * creation failures leave the installation ACTIVE so a later startup can retry.
     */
    public synchronized RecoveryReport recoverActiveInstallations(
        PluginArtifactPipeline pipeline, String frameworkApiVersion,
        PluginContextFactory contextFactory
    ) {
        if (pipeline == null || frameworkApiVersion == null || frameworkApiVersion.isBlank()
            || contextFactory == null)
            throw new IllegalArgumentException("Pipeline, API version and context factory are required");
        reconcileInterruptedOperations();
        List<PluginInstallationService.Installation> active = installations.findByStatus(PluginInstallationStatus.ACTIVE.code());
        if (active.isEmpty()) return new RecoveryReport(List.of(), List.of());

        List<PluginArtifactPipeline.StoredPluginReference> references = active.stream()
            .map(installation -> new PluginArtifactPipeline.StoredPluginReference(
                installation.pluginId(), installation.pluginVersion(),
                installation.artifactSha256(), installation.artifactKey()))
            .toList();
        List<InstallationResult> recovered = new ArrayList<>();
        List<RecoveryFailure> failures = new ArrayList<>();
        java.util.Set<String> recoveredIds = new java.util.HashSet<>();

        try (PluginArtifactPipeline.StoredScannedPluginSet scanned =
                 pipeline.scanStoredArtifacts(references, frameworkApiVersion)) {
            for (PluginArtifact artifact : scanned.plugins()) {
                String pluginId = artifact.manifest().pluginId();
                List<String> unavailableDependencies = artifact.manifest().dependencies().stream()
                    .map(PluginManifest.PluginDependency::pluginId)
                    .filter(dependencyId -> !recoveredIds.contains(dependencyId))
                    .toList();
                if (!unavailableDependencies.isEmpty()) {
                    failures.add(new RecoveryFailure(pluginId, "DEPENDENCY_NOT_RECOVERED"));
                    continue;
                }

                PluginContext context;
                try {
                    context = contextFactory.create(pluginId, artifact.manifest());
                    if (context == null)
                        throw new IllegalStateException("Plugin context factory returned null");
                } catch (RuntimeException | LinkageError contextFailure) {
                    failures.add(new RecoveryFailure(
                        pluginId, contextFailure.getClass().getSimpleName()));
                    continue;
                }

                try {
                    recovered.add(recoverActive(pluginId, scanned, artifact, context));
                    recoveredIds.add(pluginId);
                } catch (RuntimeException | LinkageError recoveryFailure) {
                    failCurrentInstallation(pluginId, "PLUGIN_RECOVERY_FAILED", recoveryFailure);
                    failures.add(new RecoveryFailure(
                        pluginId, recoveryFailure.getClass().getSimpleName()));
                }
            }
        } catch (RuntimeException | LinkageError scanFailure) {
            String failureType = scanFailure.getClass().getSimpleName();
            active.stream().map(PluginInstallationService.Installation::pluginId)
                .filter(pluginId -> !recoveredIds.contains(pluginId))
                .forEach(pluginId -> failures.add(new RecoveryFailure(pluginId, failureType)));
        }
        return new RecoveryReport(List.copyOf(recovered), List.copyOf(failures));
    }

    /**
     * Re-enables a disabled installation from its verified content-addressed artifact.
     * The complete active dependency set is scanned before the target provider is loaded.
     */
    public InstallationResult enable(String pluginId, long expectedRevision,
                                     PluginArtifactPipeline pipeline, String frameworkApiVersion,
                                     PluginContextFactory contextFactory) {
        return withPluginLock(pluginId, () -> {
            requireExpectedRevision(pluginId, expectedRevision);
            var current = installations.findRequired(pluginId);
            if (!PluginInstallationStatus.DISABLED.matches(current.status()))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Only a DISABLED plugin can be enabled: " + current.status());
            if (pipeline == null || frameworkApiVersion == null || frameworkApiVersion.isBlank()
                || contextFactory == null)
                throw new IllegalStateException("Verified plugin artifact pipeline and context factory are unavailable");

            List<PluginInstallationService.Installation> active =
                installations.findByStatus(PluginInstallationStatus.ACTIVE.code());
            List<PluginArtifactPipeline.StoredPluginReference> references = new ArrayList<>();
            for (var installation : active) {
                references.add(new PluginArtifactPipeline.StoredPluginReference(
                    installation.pluginId(), installation.pluginVersion(),
                    installation.artifactSha256(), installation.artifactKey()));
            }
            references.add(new PluginArtifactPipeline.StoredPluginReference(
                current.pluginId(), current.pluginVersion(), current.artifactSha256(), current.artifactKey()));

            try (var scanned = pipeline.scanStoredArtifacts(references, frameworkApiVersion)) {
                PluginArtifact artifact = scanned.plugins().stream()
                    .filter(candidate -> candidate.manifest().pluginId().equals(pluginId))
                    .findFirst().orElseThrow(() -> new PluginLoadException(
                        "Disabled plugin is missing from its verified artifact scan"));
                List<String> dependencyIds = artifact.manifest().dependencies().stream()
                    .map(PluginManifest.PluginDependency::pluginId).sorted().toList();
                return withPluginLocks(dependencyIds, () -> {
                    for (String dependencyId : dependencyIds) {
                        RuntimeHandle dependencyRuntime = activeRuntimes.get(dependencyId);
                        if (dependencyRuntime == null
                            || !PluginInstallationStatus.ACTIVE.matches(
                                installations.findRequired(dependencyId).status()))
                            throw new PluginInstallationService.PluginInstallationConflictException(
                                "Plugin dependency is not active in this runtime: " + dependencyId);
                    }
                    PluginContext context = contextFactory.create(pluginId, artifact.manifest());
                    if (context == null) throw new IllegalStateException("Plugin context factory returned null");
                    return enableStoredLocked(pluginId, expectedRevision, scanned, artifact, context);
                });
            }
        });
    }

    private InstallationResult enableStoredLocked(
        String pluginId, long expectedRevision,
        PluginArtifactPipeline.StoredScannedPluginSet scanned,
        PluginArtifact artifact, PluginContext context
    ) {
        var installation = installations.findRequired(pluginId);
        if (installation.revision() != expectedRevision
            || !PluginInstallationStatus.DISABLED.matches(installation.status()))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin installation changed before enablement");
        if (activeRuntimes.containsKey(pluginId) || pendingCleanup.containsKey(pluginId))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin already has an in-process runtime or pending cleanup");

        List<PluginNodeProvisioningService.BoundNode> boundNodes = provisioning.findBoundNodes(pluginId);
        Map<String, PluginNodeProvisioningService.BoundNode> boundByKey = new java.util.LinkedHashMap<>();
        for (var node : boundNodes) {
            if (boundByKey.putIfAbsent(node.contributionKey(), node) != null
                || !NodeStatus.DISABLED.matches(node.status()))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Every bound plugin Node must be uniquely bound and DISABLED before enablement");
        }
        Map<String, UUID> nodeIdsByKey = new java.util.LinkedHashMap<>();
        for (var descriptor : artifact.manifest().nodeContributions()) {
            var bound = boundByKey.get(descriptor.contributionKey());
            if (bound == null || !bound.nodeType().equals(descriptor.nodeType()))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Stored plugin manifest does not match the complete bound Node set");
            nodeIdsByKey.put(descriptor.contributionKey(), bound.nodeId());
        }
        if (nodeIdsByKey.size() != boundByKey.size() || nodeIdsByKey.isEmpty())
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Stored plugin manifest does not match the complete bound Node set");

        List<UUID> nodeIds = List.copyOf(nodeIdsByKey.values());
        LoadedPlugin loaded = null;
        boolean nodesActivated = false;
        boolean gatePublished = false;
        try {
            if (!installation.artifactSha256().equals(artifact.sha256()))
                throw new PluginLoadException("Stored artifact digest does not match installation metadata");
            PluginContext boundContext = new ManifestBoundPluginContext(
                pluginId, context, artifact.manifest(), serviceAccess);
            loaded = scanned.load(pluginId, boundContext);
            loaded.start(boundContext);

            installation = installations.transition(
                pluginId, PluginInstallationStatus.STARTED.code(), installation.revision());
            nodeLifecycle.enableDisabled(pluginId, nodeIds);
            nodesActivated = true;
            installation = installations.transition(
                pluginId, PluginInstallationStatus.ACTIVE.code(), installation.revision());

            List<GateRegistry.NodeRegistration> registrations = new ArrayList<>();
            for (var descriptor : artifact.manifest().nodeContributions()) {
                NodeContribution contribution = loaded.contributions().get(descriptor.contributionKey());
                if (contribution == null)
                    throw new PluginLoadException(
                        "Enabled provider is missing contribution " + descriptor.contributionKey());
                registrations.add(new GateRegistry.NodeRegistration(
                    new NodeManifest("1", nodeIdsByKey.get(descriptor.contributionKey()),
                        descriptor.nodeType(), descriptor.entries()),
                    contribution.handlers()));
            }
            gate.registerBatch(registrations);
            gatePublished = true;
            RuntimeHandle previous = activeRuntimes.putIfAbsent(pluginId,
                new RuntimeHandle(loaded, List.copyOf(nodeIds), artifact.manifest(), null));
            if (previous != null)
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin runtime was concurrently enabled: " + pluginId);
            return new InstallationResult(pluginId, artifact.manifest().pluginVersion(),
                artifact.sha256(), nodeIds, installation.revision());
        } catch (RuntimeException | LinkageError failure) {
            boolean drained = true;
            if (gatePublished) {
                try {
                    gate.unregisterBatch(nodeIds);
                    drained = awaitAllDrained(nodeIds);
                } catch (RuntimeException revokeFailure) {
                    failure.addSuppressed(revokeFailure);
                    drained = false;
                }
            }
            if (drained && nodesActivated) {
                try { nodeLifecycle.ensureDisabled(pluginId, nodeIds); }
                catch (RuntimeException lifecycleFailure) {
                    failure.addSuppressed(lifecycleFailure);
                    drained = false;
                }
            }
            if (loaded != null) {
                if (!drained) {
                    pendingCleanup.put(pluginId, new RuntimeHandle(
                        loaded, List.copyOf(nodeIds), artifact.manifest(), CleanupOperation.FAILED_INSTALL));
                } else {
                    try { loaded.close(); }
                    catch (RuntimeException closeFailure) {
                        failure.addSuppressed(closeFailure);
                        pendingCleanup.put(pluginId, new RuntimeHandle(
                            loaded, List.copyOf(nodeIds), artifact.manifest(), CleanupOperation.FAILED_INSTALL));
                    }
                }
            }
            failCurrentInstallation(pluginId, "PLUGIN_ENABLE_FAILED", failure);
            throw failure;
        }
    }

    /**
     * Disables an active plugin. A false result means calls are still draining;
     * the runtime handle remains retained and cleanup must be retried.
     */
    boolean disable(String pluginId) {
        return withPluginLock(pluginId, () -> disableLocked(pluginId));
    }

    public boolean disable(String pluginId, long expectedRevision) {
        return withPluginLock(pluginId, () -> {
            requireExpectedRevision(pluginId, expectedRevision);
            return disableLocked(pluginId);
        });
    }

    private boolean disableLocked(String pluginId) {
        var current = installations.findRequired(pluginId);
        if (!PluginInstallationStatus.ACTIVE.matches(current.status()))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Only an ACTIVE plugin can be disabled: " + current.status());
        if (current.revision() < 1)
            throw new PluginInstallationService.PluginInstallationConflictException("Invalid installation revision");
        requireNoActiveDependents(pluginId);
        RuntimeHandle handle = activeRuntimes.get(pluginId);
        if (handle == null)
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin runtime is not loaded; runtime recovery is required before disable");

        installations.transition(pluginId, PluginInstallationStatus.DISABLING.code(), current.revision());
        // Publish pending cleanup before removing the active handle so dependent
        // lifecycle checks never observe a gap between the two runtime states.
        pendingCleanup.put(pluginId, handle.withOperation(CleanupOperation.DISABLE));
        activeRuntimes.remove(pluginId, handle);
        return retryPendingCleanupLocked(pluginId);
    }

    /**
     * Retries cleanup retained after a failed install, disable, or uninstall.
     * The provider is never stopped or unloaded before every admitted call drains.
     */
    boolean retryPendingCleanup(String pluginId) {
        return withPluginLock(pluginId, () -> retryPendingCleanupLocked(pluginId));
    }

    public boolean retryPendingCleanup(String pluginId, long expectedRevision) {
        return withPluginLock(pluginId, () -> {
            requireExpectedRevision(pluginId, expectedRevision);
            return retryPendingCleanupLocked(pluginId);
        });
    }

    private boolean retryPendingCleanupLocked(String pluginId) {
        RuntimeHandle handle = pendingCleanup.get(pluginId);
        if (handle == null) {
            var current = installations.findRequired(pluginId);
            if (!PluginInstallationStatus.DISABLING.matches(current.status()))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "No retryable plugin cleanup exists for status " + current.status());
            // A previous process may have exited after persisting DISABLING. Its
            // process-local Gate and invocation leases no longer exist.
            List<UUID> nodeIds = provisioning.findBoundNodes(pluginId).stream()
                .map(PluginNodeProvisioningService.BoundNode::nodeId).toList();
            if (!nodeIds.isEmpty()) {
                gate.unregisterBatch(nodeIds);
                if (!awaitAllDrained(nodeIds)) return false;
                nodeLifecycle.ensureDisabled(pluginId, nodeIds);
            }
            current = installations.findRequired(pluginId);
            installations.transition(pluginId, PluginInstallationStatus.DISABLED.code(), current.revision());
            return true;
        }
        gate.unregisterBatch(handle.nodeIds());
        if (!awaitAllDrained(handle.nodeIds())) return false;

        nodeLifecycle.ensureDisabled(pluginId, handle.nodeIds());

        // Keep the handle and DISABLING state if close fails: it is the only
        // in-process reference capable of retrying provider/classloader cleanup.
        handle.loaded().close();

        if (handle.operation() == CleanupOperation.DISABLE) {
            var current = installations.findRequired(pluginId);
            installations.transition(pluginId, PluginInstallationStatus.DISABLED.code(), current.revision());
        }
        pendingCleanup.remove(pluginId, handle);
        return true;
    }

    /**
     * Uninstalls a plugin without deleting its Nodes. Bound Nodes are archived
     * and bindings released; the installation record remains as an audit record.
     */
    boolean uninstall(String pluginId) {
        return withPluginLock(pluginId, () -> uninstallLocked(pluginId));
    }

    public boolean uninstall(String pluginId, long expectedRevision) {
        return withPluginLock(pluginId, () -> {
            requireExpectedRevision(pluginId, expectedRevision);
            return uninstallLocked(pluginId);
        });
    }

    private boolean uninstallLocked(String pluginId) {
        requireNoActiveDependents(pluginId);
        var current = installations.findRequired(pluginId);
        if (PluginInstallationStatus.ACTIVE.matches(current.status())) {
            if (!activeRuntimes.containsKey(pluginId))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "ACTIVE installation has no local runtime handle; refusing unsafe uninstall");
            if (!disableLocked(pluginId)) return false;
            current = installations.findRequired(pluginId);
        } else if (PluginInstallationStatus.DISABLING.matches(current.status())
            && !pendingCleanup.containsKey(pluginId)) {
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Disable cleanup is pending reconciliation; refusing unsafe uninstall");
        } else if (pendingCleanup.containsKey(pluginId)) {
            if (!retryPendingCleanupLocked(pluginId)) return false;
            current = installations.findRequired(pluginId);
        }

        if (!PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
            current = installations.transition(pluginId, PluginInstallationStatus.UNINSTALLING.code(), current.revision());
        }
        nodeLifecycle.archiveBoundNodes(pluginId);
        return true;
    }

    private void requireNoActiveDependents(String pluginId) {
        for (var entry : activeRuntimes.entrySet()) {
            if (entry.getKey().equals(pluginId)) continue;
            if (dependsOn(entry.getValue(), pluginId))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin has an active dependent: " + entry.getKey());
        }
        for (var entry : pendingCleanup.entrySet()) {
            if (entry.getKey().equals(pluginId)) continue;
            if (dependsOn(entry.getValue(), pluginId))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin has a dependent runtime awaiting cleanup: " + entry.getKey());
        }
    }

    private boolean dependsOn(RuntimeHandle runtime, String pluginId) {
        return runtime.manifest().dependencies().stream()
            .anyMatch(dependency -> dependency.pluginId().equals(pluginId));
    }

    private void reconcileInterruptedOperations() {
        // The supported v1 topology is one active Core process. During startup,
        // no invocation or provider from the previous process can remain live.
        for (var installation : installations.findByStatus(PluginInstallationStatus.DISABLING.code())) {
            try {
                List<UUID> nodeIds = provisioning.findBoundNodes(installation.pluginId()).stream()
                    .map(PluginNodeProvisioningService.BoundNode::nodeId).toList();
                if (!nodeIds.isEmpty()) nodeLifecycle.ensureDisabled(installation.pluginId(), nodeIds);
                var current = installations.findRequired(installation.pluginId());
                if (PluginInstallationStatus.DISABLING.matches(current.status()))
                    installations.transition(installation.pluginId(), PluginInstallationStatus.DISABLED.code(),
                        current.revision());
            } catch (RuntimeException reconciliationFailure) {
                LOGGER.log(System.Logger.Level.WARNING,
                    "Plugin disable reconciliation remains pending for " + installation.pluginId(),
                    reconciliationFailure);
            }
        }
        for (var installation : installations.findByStatus(PluginInstallationStatus.PROVISIONED.code())) {
            try {
                var current = installations.findRequired(installation.pluginId());
                if (PluginInstallationStatus.PROVISIONED.matches(current.status()))
                    installations.fail(installation.pluginId(), "PLUGIN_START_INTERRUPTED", current.revision());
            } catch (RuntimeException reconciliationFailure) {
                LOGGER.log(System.Logger.Level.WARNING,
                    "Plugin provisioned-install reconciliation remains pending for " + installation.pluginId(),
                    reconciliationFailure);
            }
        }
        for (var installation : installations.findByStatus(PluginInstallationStatus.STARTED.code())) {
            try {
                List<PluginNodeProvisioningService.BoundNode> bound =
                    provisioning.findBoundNodes(installation.pluginId());
                List<String> nodeStatuses = bound.stream()
                    .map(PluginNodeProvisioningService.BoundNode::status).toList();
                boolean allPending = !nodeStatuses.isEmpty()
                    && nodeStatuses.stream().allMatch(NodeStatus.PENDING::matches);
                boolean allRuntimeStates = nodeStatuses.stream().allMatch(status ->
                    NodeStatus.ACTIVE.matches(status) || NodeStatus.DISABLED.matches(status));
                if (!nodeStatuses.isEmpty() && allRuntimeStates
                    && nodeStatuses.stream().anyMatch(NodeStatus.ACTIVE::matches)) {
                    nodeLifecycle.ensureDisabled(installation.pluginId(),
                        bound.stream().map(PluginNodeProvisioningService.BoundNode::nodeId).toList());
                } else if (!nodeStatuses.isEmpty() && !allPending && !allRuntimeStates) {
                    throw new PluginInstallationService.PluginInstallationConflictException(
                        "Interrupted plugin start has an inconsistent bound Node state");
                }
                var current = installations.findRequired(installation.pluginId());
                if (PluginInstallationStatus.STARTED.matches(current.status()))
                    installations.fail(installation.pluginId(), "PLUGIN_START_INTERRUPTED", current.revision());
            } catch (RuntimeException reconciliationFailure) {
                LOGGER.log(System.Logger.Level.WARNING,
                    "Plugin started-install reconciliation remains pending for " + installation.pluginId(),
                    reconciliationFailure);
            }
        }
        for (var installation : installations.findByStatus(PluginInstallationStatus.UNINSTALLING.code())) {
            try {
                nodeLifecycle.archiveBoundNodes(installation.pluginId());
            } catch (RuntimeException reconciliationFailure) {
                LOGGER.log(System.Logger.Level.WARNING,
                    "Plugin uninstall reconciliation remains pending for " + installation.pluginId(),
                    reconciliationFailure);
            }
        }
    }

    private void requireExpectedRevision(String pluginId, long expectedRevision) {
        if (pluginId == null || pluginId.isBlank() || expectedRevision < 1)
            throw new IllegalArgumentException("Plugin ID and positive expected revision are required");
        var current = installations.findRequired(pluginId);
        if (current.revision() != expectedRevision)
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin installation revision conflict");
    }

    private <T> T withPluginLocks(List<String> pluginIds, Supplier<T> operation) {
        List<ReentrantLock> locks = pluginIds.stream().distinct().sorted()
            .map(pluginId -> lifecycleLocks.computeIfAbsent(pluginId, ignored -> new ReentrantLock()))
            .toList();
        locks.forEach(ReentrantLock::lock);
        try {
            return operation.get();
        } finally {
            for (int index = locks.size() - 1; index >= 0; index--)
                locks.get(index).unlock();
        }
    }

    private <T> T withPluginLock(String pluginId, Supplier<T> operation) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");
        ReentrantLock lock = lifecycleLocks.computeIfAbsent(pluginId, ignored -> new ReentrantLock());
        lock.lock();
        try {
            return operation.get();
        } finally {
            lock.unlock();
        }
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

    private void failCurrentInstallation(String pluginId, String failureCode, Throwable original) {
        try {
            var current = installations.findRequired(pluginId);
            if (!PluginInstallationStatus.FAILED.matches(current.status()) && !PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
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
                            PluginManifest manifest,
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
                drained = false;
            }
        }

        if (loaded != null) {
            if (!drained) {
                pendingCleanup.put(pluginId, new RuntimeHandle(loaded, List.copyOf(nodeIds), manifest, CleanupOperation.FAILED_INSTALL));
            } else {
                try {
                    loaded.close();
                } catch (RuntimeException closeFailure) {
                    originalFailure.addSuppressed(closeFailure);
                    pendingCleanup.put(pluginId, new RuntimeHandle(loaded, List.copyOf(nodeIds), manifest,
                        CleanupOperation.FAILED_INSTALL));
                }
            }
        }

        if (installation != null) {
            try {
                var current = installations.findRequired(pluginId);
                if (!PluginInstallationStatus.FAILED.matches(current.status()) && !PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
                    installations.fail(pluginId, "PLUGIN_INSTALL_FAILED", current.revision());
                }
            } catch (RuntimeException persistenceFailure) {
                originalFailure.addSuppressed(persistenceFailure);
            }
        }
    }

    /**
     * Gracefully releases in-process plugin runtimes during application shutdown.
     * ACTIVE installation and Node records remain ACTIVE so the next process can
     * recover them from their verified durable artifacts.
     */
    @jakarta.annotation.PreDestroy
    public synchronized void shutdown() {
        RuntimeException failure = null;
        for (var entry : List.copyOf(activeRuntimes.entrySet())) {
            String pluginId = entry.getKey();
            RuntimeHandle handle = entry.getValue();
            try {
                gate.unregisterBatch(handle.nodeIds());
            } catch (RuntimeException revokeFailure) {
                failure = appendFailure(failure, "Cannot revoke plugin Gate entries: " + pluginId, revokeFailure);
                continue;
            }
            if (!awaitAllDrained(handle.nodeIds())) {
                failure = appendFailure(failure, "Plugin invocations did not drain before shutdown: " + pluginId,
                    new IllegalStateException("Invocation drain timeout or interruption"));
                continue;
            }
            try {
                handle.loaded().close();
            } catch (RuntimeException closeFailure) {
                failure = appendFailure(failure, "Cannot close plugin runtime: " + pluginId, closeFailure);
            } finally {
                activeRuntimes.remove(pluginId, handle);
            }
        }

        for (var entry : List.copyOf(pendingCleanup.entrySet())) {
            String pluginId = entry.getKey();
            RuntimeHandle handle = entry.getValue();
            try {
                gate.unregisterBatch(handle.nodeIds());
            } catch (RuntimeException revokeFailure) {
                failure = appendFailure(failure, "Cannot revoke pending plugin Gate entries: " + pluginId,
                    revokeFailure);
                continue;
            }
            if (!awaitAllDrained(handle.nodeIds())) {
                failure = appendFailure(failure, "Pending plugin invocations did not drain before shutdown: " + pluginId,
                    new IllegalStateException("Invocation drain timeout or interruption"));
                continue;
            }
            try {
                nodeLifecycle.ensureDisabled(pluginId, handle.nodeIds());
            } catch (RuntimeException lifecycleFailure) {
                failure = appendFailure(failure, "Cannot disable pending plugin Nodes: " + pluginId,
                    lifecycleFailure);
                continue;
            }

            try {
                handle.loaded().close();
            } catch (RuntimeException closeFailure) {
                failure = appendFailure(failure, "Cannot close pending plugin runtime: " + pluginId,
                    closeFailure);
                // Process shutdown will release process-local resources. Keep durable
                // DISABLING/FAILED state for deterministic reconciliation on next startup.
                continue;
            }

            if (handle.operation() == CleanupOperation.DISABLE) {
                try {
                    var current = installations.findRequired(pluginId);
                    installations.transition(pluginId, PluginInstallationStatus.DISABLED.code(), current.revision());
                } catch (RuntimeException persistenceFailure) {
                    failure = appendFailure(failure, "Cannot persist disabled plugin state: " + pluginId,
                        persistenceFailure);
                    continue;
                }
            }
            pendingCleanup.remove(pluginId, handle);
        }
        if (failure != null) throw failure;
    }

    private RuntimeException appendFailure(RuntimeException aggregate, String message, RuntimeException cause) {
        RuntimeException next = new IllegalStateException(message, cause);
        if (aggregate == null) return next;
        aggregate.addSuppressed(next);
        return aggregate;
    }

    public record InstallationResult(String pluginId, String pluginVersion,
                                      String artifactSha256, List<UUID> nodeIds,
                                      long installationRevision) {}

    public record RecoveryFailure(String pluginId, String failureType) {}

    public record RecoveryReport(List<InstallationResult> recovered,
                                 List<RecoveryFailure> failures) {}

    private enum CleanupOperation { FAILED_INSTALL, DISABLE }

    private record RuntimeHandle(LoadedPlugin loaded, List<UUID> nodeIds,
                                 PluginManifest manifest, CleanupOperation operation) {
        RuntimeHandle withOperation(CleanupOperation nextOperation) {
            return new RuntimeHandle(loaded, nodeIds, manifest, nextOperation);
        }
    }
}
