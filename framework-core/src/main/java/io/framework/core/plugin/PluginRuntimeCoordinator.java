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
    private final PluginServiceAccessService serviceAccess;
    private final ExclusiveHostStoreSpiLifecycle exclusiveHostStores;
    private final Map<String, RuntimeHandle> activeRuntimes = new ConcurrentHashMap<>();
    private final Map<String, RuntimeHandle> pendingCleanup = new ConcurrentHashMap<>();

    public PluginRuntimeCoordinator(PluginInstallationService installations,
                                    PluginNodeProvisioningService provisioning,
                                    PluginNodeLifecycleService nodeLifecycle,
                                    GateRegistry gate,
                                    PluginServiceAccessService serviceAccess,
                                    ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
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
        this.exclusiveHostStores = exclusiveHostStores;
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
            exclusiveHostStores.registerForOwner(pluginId);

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
            RuntimeHandle handle = new RuntimeHandle(loaded, List.copyOf(nodeIds), null);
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
            var manifest = artifact.manifest();
            PluginContext boundContext = new ManifestBoundPluginContext(pluginId, context, manifest, serviceAccess);
            loaded = storedSet.load(pluginId, boundContext);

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
            exclusiveHostStores.registerForOwner(pluginId);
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
                new RuntimeHandle(loaded, List.copyOf(nodeIds), null));
            if (previous != null)
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin runtime was concurrently recovered: " + pluginId);
            return new InstallationResult(pluginId, installation.pluginVersion(),
                installation.artifactSha256(), List.copyOf(nodeIds), installation.revision());
        } catch (RuntimeException | LinkageError failure) {
            exclusiveHostStores.unregisterForOwner(pluginId);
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
                }
                if (loaded != null) {
                    try { loaded.close(); } catch (RuntimeException closeFailure) {
                        failure.addSuppressed(closeFailure);
                    }
                }
            } else if (loaded != null) {
                pendingCleanup.put(pluginId,
                    new RuntimeHandle(loaded, List.copyOf(nodeIds), CleanupOperation.FAILED_INSTALL));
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
     * Disables an active plugin. {@link PluginLifecycleOutcome#PENDING} means calls are
     * still draining; the runtime handle remains retained for {@link #retryPendingCleanup}.
     */
    public synchronized LifecycleResult disable(String pluginId, long expectedRevision) {
        var current = requireRevision(pluginId, expectedRevision);
        if (!PluginInstallationStatus.ACTIVE.matches(current.status()))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Only an ACTIVE plugin can be disabled: " + current.status());
        RuntimeHandle handle = activeRuntimes.get(pluginId);
        if (handle == null)
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin runtime is not loaded; runtime recovery is required before disable");

        installations.transition(pluginId, PluginInstallationStatus.DISABLING.code(), expectedRevision);
        exclusiveHostStores.unregisterForOwner(pluginId);
        RuntimeHandle disabling = handle.withOperation(CleanupOperation.DISABLE);
        activeRuntimes.remove(pluginId, handle);
        pendingCleanup.put(pluginId, disabling);
        return finishPendingCleanup(pluginId, disabling);
    }

    /** @deprecated use {@link #disable(String, long)} */
    @Deprecated
    public synchronized boolean disable(String pluginId) {
        return disable(pluginId, installations.findRequired(pluginId).revision()).completed();
    }

    /**
     * Retries cleanup retained after a failed install or disable.
     * The provider is never stopped or unloaded before every admitted call drains.
     * Close failure retains the process-local handle for another retry.
     */
    public synchronized LifecycleResult retryPendingCleanup(String pluginId, long expectedRevision) {
        var current = requireRevision(pluginId, expectedRevision);
        RuntimeHandle handle = pendingCleanup.get(pluginId);
        if (handle == null) {
            if (PluginInstallationStatus.DISABLED.matches(current.status())
                || PluginInstallationStatus.UNINSTALLING.matches(current.status())
                || PluginInstallationStatus.FAILED.matches(current.status())) {
                return LifecycleResult.completed(current);
            }
            throw new PluginInstallationService.PluginInstallationConflictException(
                "No pending plugin cleanup handle for status " + current.status());
        }
        if (handle.operation() == CleanupOperation.DISABLE
            && !PluginInstallationStatus.DISABLING.matches(current.status())) {
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Disable cleanup requires DISABLING status: " + current.status());
        }
        return finishPendingCleanup(pluginId, handle);
    }

    /** @deprecated use {@link #retryPendingCleanup(String, long)} */
    @Deprecated
    public synchronized boolean retryPendingCleanup(String pluginId) {
        return retryPendingCleanup(pluginId, installations.findRequired(pluginId).revision()).completed();
    }

    /**
     * Uninstalls a disabled or failed plugin without deleting Nodes. Bound Nodes are
     * archived and bindings released; the installation record remains as an audit record.
     * ACTIVE installations must be disabled first. Missing process-local runtime for an
     * ACTIVE record fails closed.
     */
    public synchronized LifecycleResult uninstall(String pluginId, long expectedRevision) {
        var current = requireRevision(pluginId, expectedRevision);

        if (PluginInstallationStatus.ACTIVE.matches(current.status())) {
            if (!activeRuntimes.containsKey(pluginId))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "ACTIVE installation has no process-local runtime; recover before uninstall");
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Disable the plugin before uninstall");
        }

        if (pendingCleanup.containsKey(pluginId)) {
            LifecycleResult cleanup = retryPendingCleanup(pluginId, expectedRevision);
            if (!cleanup.completed()) return cleanup;
            current = installations.findRequired(pluginId);
        }

        if (PluginInstallationStatus.DISABLING.matches(current.status()))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin disable cleanup is incomplete; retry cleanup before uninstall");

        if (!PluginInstallationStatus.DISABLED.matches(current.status())
            && !PluginInstallationStatus.FAILED.matches(current.status())
            && !PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Only DISABLED, FAILED, or UNINSTALLING installations can be uninstalled: "
                    + current.status());
        }

        if (!PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
            nodeLifecycle.assertNoExternalDependents(pluginId);
            installations.transition(pluginId,
                PluginInstallationStatus.UNINSTALLING.code(), current.revision());
        }
        nodeLifecycle.archiveBoundNodes(pluginId);
        return LifecycleResult.completed(installations.findRequired(pluginId));
    }

    /** @deprecated use {@link #uninstall(String, long)} */
    @Deprecated
    public synchronized boolean uninstall(String pluginId) {
        var current = installations.findRequired(pluginId);
        if (PluginInstallationStatus.ACTIVE.matches(current.status())) {
            LifecycleResult disabled = disable(pluginId, current.revision());
            if (!disabled.completed()) return false;
            current = installations.findRequired(pluginId);
        }
        return uninstall(pluginId, current.revision()).completed();
    }

    /**
     * Installs one first-party release selected by plugin identity and version.
     * The release root is deployment-owned; callers never supply a path or JAR bytes.
     */
    public synchronized LifecycleResult installFromRelease(
        String pluginId, String pluginVersion, FirstPartyPluginReleaseSource releases,
        PluginContextFactory contextFactory
    ) {
        if (pluginId == null || pluginId.isBlank() || pluginVersion == null || pluginVersion.isBlank())
            throw new IllegalArgumentException("pluginId and pluginVersion are required");
        if (releases == null || contextFactory == null)
            throw new IllegalArgumentException("Release source and context factory are required");

        try (PluginArtifactPipeline.ScannedPluginSet scanned = releases.openScan()) {
            // Resolve the release identity first so a missing version is not masked by
            // an already-loaded runtime for the same pluginId.
            PluginArtifact artifact = releases.requireRelease(scanned, pluginId, pluginVersion);
            if (activeRuntimes.containsKey(pluginId) || pendingCleanup.containsKey(pluginId))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin already has an in-process runtime: " + pluginId);
            List<String> unavailableDependencies = artifact.manifest().dependencies().stream()
                .map(PluginManifest.PluginDependency::pluginId)
                .filter(dependencyId -> !activeRuntimes.containsKey(dependencyId))
                .toList();
            if (!unavailableDependencies.isEmpty())
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin dependencies are not active in-process: " + unavailableDependencies);

            PluginContext context = contextFactory.create(pluginId, artifact.manifest());
            if (context == null)
                throw new IllegalStateException("Plugin context factory returned null");
            InstallationResult installed = install(scanned, artifact, context);
            return LifecycleResult.completed(installations.findRequired(installed.pluginId()));
        }
    }

    /**
     * Re-enables a DISABLED installation from its verified durable artifact.
     * Dependencies must already be ACTIVE in-process; publication is atomic.
     */
    public synchronized LifecycleResult enable(
        String pluginId, long expectedRevision,
        PluginArtifactPipeline pipeline, String frameworkApiVersion,
        PluginContextFactory contextFactory
    ) {
        if (pipeline == null || frameworkApiVersion == null || frameworkApiVersion.isBlank()
            || contextFactory == null)
            throw new IllegalArgumentException("Pipeline, API version and context factory are required");

        var current = requireRevision(pluginId, expectedRevision);
        if (!PluginInstallationStatus.DISABLED.matches(current.status()))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Only a DISABLED plugin can be enabled: " + current.status());
        if (activeRuntimes.containsKey(pluginId) || pendingCleanup.containsKey(pluginId))
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin already has an in-process runtime: " + pluginId);

        List<PluginInstallationService.Installation> active =
            installations.findByStatus(PluginInstallationStatus.ACTIVE.code());
        List<PluginArtifactPipeline.StoredPluginReference> references = new java.util.ArrayList<>();
        references.add(new PluginArtifactPipeline.StoredPluginReference(
            current.pluginId(), current.pluginVersion(),
            current.artifactSha256(), current.artifactKey()));
        for (var installation : active) {
            references.add(new PluginArtifactPipeline.StoredPluginReference(
                installation.pluginId(), installation.pluginVersion(),
                installation.artifactSha256(), installation.artifactKey()));
        }

        LoadedPlugin loaded = null;
        List<UUID> nodeIds = List.of();
        boolean nodesActivated = false;
        boolean gatePublished = false;
        boolean startedTransitioned = false;
        try (PluginArtifactPipeline.StoredScannedPluginSet scanned =
                 pipeline.scanStoredArtifacts(references, frameworkApiVersion)) {
            PluginArtifact artifact = scanned.plugins().stream()
                .filter(candidate -> candidate.manifest().pluginId().equals(pluginId))
                .findFirst()
                .orElseThrow(() -> new PluginLoadException(
                    "Disabled plugin artifact was not part of the verified scan"));
            if (!current.artifactSha256().equals(artifact.sha256()))
                throw new PluginLoadException("Stored artifact digest does not match installation metadata");

            List<String> unavailableDependencies = artifact.manifest().dependencies().stream()
                .map(PluginManifest.PluginDependency::pluginId)
                .filter(dependencyId -> !activeRuntimes.containsKey(dependencyId))
                .toList();
            if (!unavailableDependencies.isEmpty())
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin dependencies are not active in-process: " + unavailableDependencies);

            List<PluginNodeProvisioningService.BoundNode> boundNodes =
                provisioning.findBoundNodes(pluginId);
            Map<String, PluginNodeProvisioningService.BoundNode> boundByKey = new java.util.LinkedHashMap<>();
            for (var node : boundNodes) {
                if (boundByKey.putIfAbsent(node.contributionKey(), node) != null)
                    throw new PluginInstallationService.PluginInstallationConflictException(
                        "Duplicate persisted Node contribution binding: " + node.contributionKey());
                if (!NodeStatus.DISABLED.matches(node.status()))
                    throw new PluginInstallationService.PluginInstallationConflictException(
                        "Persisted plugin Node must be DISABLED before enable: "
                            + node.contributionKey());
            }
            nodeIds = boundNodes.stream()
                .map(PluginNodeProvisioningService.BoundNode::nodeId).toList();
            if (nodeIds.isEmpty())
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Disabled plugin has no bound Nodes to enable");

            var manifest = artifact.manifest();
            Map<String, UUID> declared = new java.util.LinkedHashMap<>();
            for (var descriptor : manifest.nodeContributions()) {
                var bound = boundByKey.get(descriptor.contributionKey());
                if (bound == null || !bound.nodeType().equals(descriptor.nodeType()))
                    throw new PluginInstallationService.PluginInstallationConflictException(
                        "Persisted Node bindings do not match the stored plugin manifest");
                declared.put(descriptor.contributionKey(), bound.nodeId());
            }
            if (!declared.keySet().equals(boundByKey.keySet()))
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Stored plugin manifest does not match the complete bound Node set");

            PluginContext context = contextFactory.create(pluginId, manifest);
            if (context == null)
                throw new IllegalStateException("Plugin context factory returned null");
            PluginContext boundContext = new ManifestBoundPluginContext(
                pluginId, context, manifest, serviceAccess);
            loaded = scanned.load(pluginId, boundContext);
            loaded.start(boundContext);

            current = installations.transition(pluginId,
                PluginInstallationStatus.STARTED.code(), expectedRevision);
            startedTransitioned = true;

            nodeLifecycle.enableDisabled(pluginId, nodeIds);
            nodesActivated = true;

            installations.transition(pluginId,
                PluginInstallationStatus.ACTIVE.code(), current.revision());
            exclusiveHostStores.registerForOwner(pluginId);

            List<GateRegistry.NodeRegistration> registrations = new ArrayList<>();
            for (var descriptor : manifest.nodeContributions()) {
                NodeContribution contribution = loaded.contributions().get(descriptor.contributionKey());
                if (contribution == null)
                    throw new PluginLoadException(
                        "Enabled provider is missing contribution " + descriptor.contributionKey());
                registrations.add(new GateRegistry.NodeRegistration(
                    new NodeManifest("1", declared.get(descriptor.contributionKey()),
                        descriptor.nodeType(), descriptor.entries()),
                    contribution.handlers()));
            }
            gate.registerBatch(registrations);
            gatePublished = true;

            RuntimeHandle previous = activeRuntimes.putIfAbsent(pluginId,
                new RuntimeHandle(loaded, List.copyOf(nodeIds), null));
            if (previous != null)
                throw new PluginInstallationService.PluginInstallationConflictException(
                    "Plugin runtime was concurrently enabled: " + pluginId);
            return LifecycleResult.completed(installations.findRequired(pluginId));
        } catch (RuntimeException | LinkageError failure) {
            compensateEnable(pluginId, loaded, nodeIds, nodesActivated, gatePublished,
                startedTransitioned, failure);
            throw failure;
        }
    }

    private LifecycleResult finishPendingCleanup(String pluginId, RuntimeHandle handle) {
        gate.unregisterBatch(handle.nodeIds());
        if (!awaitAllDrained(handle.nodeIds()))
            return LifecycleResult.pending(installations.findRequired(pluginId));

        nodeLifecycle.ensureDisabled(pluginId, handle.nodeIds());

        try {
            handle.loaded().close();
        } catch (RuntimeException closeFailure) {
            // Retain the handle so cleanup remains retryable; do not mark DISABLED/FAILED here.
            throw closeFailure;
        }

        if (handle.operation() == CleanupOperation.DISABLE) {
            var current = installations.findRequired(pluginId);
            installations.transition(pluginId, PluginInstallationStatus.DISABLED.code(),
                current.revision());
        }
        pendingCleanup.remove(pluginId, handle);
        return LifecycleResult.completed(installations.findRequired(pluginId));
    }

    private void compensateEnable(String pluginId, LoadedPlugin loaded, List<UUID> nodeIds,
                                  boolean nodesActivated, boolean gatePublished,
                                  boolean startedTransitioned, Throwable originalFailure) {
        exclusiveHostStores.unregisterForOwner(pluginId);
        boolean drained = true;
        if (gatePublished) {
            try {
                gate.unregisterBatch(nodeIds);
                drained = awaitAllDrained(nodeIds);
            } catch (RuntimeException revokeFailure) {
                originalFailure.addSuppressed(revokeFailure);
                drained = false;
            }
        }
        if (drained && nodesActivated) {
            try {
                nodeLifecycle.ensureDisabled(pluginId, nodeIds);
            } catch (RuntimeException lifecycleFailure) {
                originalFailure.addSuppressed(lifecycleFailure);
            }
        }
        if (loaded != null) {
            if (!drained) {
                pendingCleanup.put(pluginId,
                    new RuntimeHandle(loaded, List.copyOf(nodeIds), CleanupOperation.FAILED_INSTALL));
            } else {
                try {
                    loaded.close();
                } catch (RuntimeException closeFailure) {
                    originalFailure.addSuppressed(closeFailure);
                }
            }
        }
        if (startedTransitioned) {
            failCurrentInstallation(pluginId, "PLUGIN_ENABLE_FAILED", originalFailure);
        }
    }

    private PluginInstallationService.Installation requireRevision(String pluginId, long expectedRevision) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be a positive integer");
        var current = installations.findRequired(pluginId);
        if (current.revision() != expectedRevision)
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Plugin installation revision conflict");
        return current;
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
                            Throwable originalFailure) {
        exclusiveHostStores.unregisterForOwner(pluginId);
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
                pendingCleanup.put(pluginId, new RuntimeHandle(loaded, List.copyOf(nodeIds), CleanupOperation.FAILED_INSTALL));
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
                exclusiveHostStores.unregisterForOwner(pluginId);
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
                // Retain the pending handle; durable state must not claim DISABLED.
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
                                      long installationRevision) {
        public InstallationResult {
            nodeIds = List.copyOf(nodeIds);
        }
    }

    public record RecoveryFailure(String pluginId, String failureType) {}

    public record RecoveryReport(List<InstallationResult> recovered,
                                 List<RecoveryFailure> failures) {
        public RecoveryReport {
            recovered = List.copyOf(recovered);
            failures = List.copyOf(failures);
        }
    }

    public record LifecycleResult(String pluginId, String status, long revision,
                                  String outcome, boolean completed) {
        static LifecycleResult completed(PluginInstallationService.Installation installation) {
            return new LifecycleResult(installation.pluginId(), installation.status(),
                installation.revision(), PluginLifecycleOutcome.COMPLETED, true);
        }

        static LifecycleResult pending(PluginInstallationService.Installation installation) {
            return new LifecycleResult(installation.pluginId(), installation.status(),
                installation.revision(), PluginLifecycleOutcome.PENDING, false);
        }
    }

    private enum CleanupOperation { FAILED_INSTALL, DISABLE }

    private record RuntimeHandle(LoadedPlugin loaded, List<UUID> nodeIds,
                                 CleanupOperation operation) {
        RuntimeHandle withOperation(CleanupOperation nextOperation) {
            return new RuntimeHandle(loaded, nodeIds, nextOperation);
        }
    }
}
