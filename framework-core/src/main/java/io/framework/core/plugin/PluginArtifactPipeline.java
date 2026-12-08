package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.PluginContext;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * Enforces the only supported path from an uploaded plugin directory to
 * metadata scanning and provider loading: immutable staged bytes.
 */
public final class PluginArtifactPipeline {
    private final PluginArtifactStager stager;
    private final PluginScanner scanner;
    private final PluginProviderLoader loader;
    private final PluginArtifactStore artifactStore;
    private final Path artifactStoreRoot;

    public PluginArtifactPipeline(Path stagingRoot, Path artifactStoreRoot, ObjectMapper mapper) {
        this(new PluginArtifactStager(stagingRoot), new PluginScanner(mapper),
            new PluginProviderLoader(), new PluginArtifactStore(artifactStoreRoot),
            artifactStoreRoot.toAbsolutePath().normalize());
    }

    PluginArtifactPipeline(PluginArtifactStager stager, PluginScanner scanner,
                           PluginProviderLoader loader, PluginArtifactStore artifactStore) {
        this(stager, scanner, loader, artifactStore, null);
    }

    private PluginArtifactPipeline(PluginArtifactStager stager, PluginScanner scanner,
                                   PluginProviderLoader loader, PluginArtifactStore artifactStore,
                                   Path artifactStoreRoot) {
        this.stager = stager;
        this.scanner = scanner;
        this.loader = loader;
        this.artifactStore = artifactStore;
        this.artifactStoreRoot = artifactStoreRoot;
    }

    public ScannedPluginSet scan(Path sourceDirectory, String frameworkApiVersion) {
        PluginArtifactStager.StagedPluginSet staged = stager.stage(sourceDirectory);
        try {
            PluginScanResult result = scanner.scan(staged.directory(), frameworkApiVersion);
            return new ScannedPluginSet(staged, result, loader, artifactStore);
        } catch (RuntimeException failure) {
            try {
                staged.close();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    /**
     * Re-scans a durable content-addressed artifact before loading it after a
     * process restart. Provider classes are not trusted from database metadata.
     */
    public LoadedStoredPlugin loadStoredArtifact(String artifactKey, String expectedPluginId,
                                                  String expectedPluginVersion,
                                                  String frameworkApiVersion, PluginContext context) {
        if (artifactStoreRoot == null)
            throw new IllegalStateException("Stored-artifact recovery requires a configured artifact store root");
        if (expectedPluginId == null || expectedPluginId.isBlank()
            || expectedPluginVersion == null || expectedPluginVersion.isBlank()
            || frameworkApiVersion == null || frameworkApiVersion.isBlank()
            || context == null)
            throw new IllegalArgumentException("Plugin identity, API version and context are required");

        PluginArtifactStore.StoredArtifact stored = artifactStore.verify(artifactKey);
        Path recoverySource = null;
        LoadedPlugin loaded = null;
        RuntimeException runtimeFailure = null;
        LinkageError linkageFailure = null;
        try {
            recoverySource = Files.createTempDirectory(artifactStoreRoot, ".recovery-");
            Path sourceJar = recoverySource.resolve("recovery.jar");
            Files.copy(stored.path(), sourceJar, StandardCopyOption.COPY_ATTRIBUTES);
            Files.writeString(recoverySource.resolve("recovery.jar.sha256"),
                stored.sha256(), StandardCharsets.US_ASCII);

            try (ScannedPluginSet scanned = scan(recoverySource, frameworkApiVersion)) {
                if (scanned.plugins().size() != 1)
                    throw new PluginLoadException("A stored plugin artifact must scan to exactly one plugin");
                PluginArtifact discovered = scanned.plugins().get(0);
                if (!expectedPluginId.equals(discovered.manifest().pluginId())
                    || !expectedPluginVersion.equals(discovered.manifest().pluginVersion())
                    || !stored.sha256().equals(discovered.sha256()))
                    throw new PluginLoadException("Stored artifact identity does not match installation metadata");

                PluginArtifact durable = new PluginArtifact(stored.path(), stored.sha256(),
                    discovered.manifest(), discovered.providerClass());
                loaded = scanned.loadStored(durable, context);
                return new LoadedStoredPlugin(durable, loaded);
            }
        } catch (RuntimeException failure) {
            runtimeFailure = failure;
            throw failure;
        } catch (LinkageError failure) {
            linkageFailure = failure;
            throw failure;
        } catch (IOException failure) {
            PluginLoadException wrapped = new PluginLoadException(
                "Cannot prepare stored plugin artifact for recovery", failure);
            runtimeFailure = wrapped;
            throw wrapped;
        } finally {
            if (recoverySource != null) {
                try {
                    List<Path> recoveryFiles;
                    try (var paths = Files.list(recoverySource)) {
                        recoveryFiles = paths.toList();
                    }
                    for (Path path : recoveryFiles) Files.deleteIfExists(path);
                    Files.deleteIfExists(recoverySource);
                } catch (IOException cleanupFailure) {
                    PluginLoadException wrapped = new PluginLoadException(
                        "Cannot clean stored-artifact recovery workspace", cleanupFailure);
                    if (loaded != null) {
                        try { loaded.close(); } catch (RuntimeException closeFailure) {
                            wrapped.addSuppressed(closeFailure);
                        }
                    }
                    if (runtimeFailure != null) runtimeFailure.addSuppressed(wrapped);
                    else if (linkageFailure != null) linkageFailure.addSuppressed(wrapped);
                    else throw wrapped;
                }
            }
        }
    }

    public record LoadedStoredPlugin(PluginArtifact artifact, LoadedPlugin loaded) {}

    public static final class ScannedPluginSet implements AutoCloseable {
        private final PluginArtifactStager.StagedPluginSet staged;
        private final PluginScanResult scanResult;
        private final PluginProviderLoader loader;
        private final PluginArtifactStore artifactStore;
        private boolean closed;

        private ScannedPluginSet(PluginArtifactStager.StagedPluginSet staged, PluginScanResult scanResult,
                                 PluginProviderLoader loader, PluginArtifactStore artifactStore) {
            this.staged = staged;
            this.scanResult = scanResult;
            this.loader = loader;
            this.artifactStore = artifactStore;
        }

        public List<PluginArtifact> plugins() {
            ensureOpen();
            return scanResult.plugins();
        }

        public synchronized PluginArtifact persist(PluginArtifact artifact) {
            ensureOpen();
            requireScannedArtifact(artifact);
            PluginArtifactStore.StoredArtifact stored = artifactStore.put(artifact.path(), artifact.sha256());
            return new PluginArtifact(stored.path(), stored.sha256(), artifact.manifest(), artifact.providerClass());
        }

        public synchronized LoadedPlugin loadStored(PluginArtifact storedArtifact, PluginContext context) {
            ensureOpen();
            if (storedArtifact == null) throw new PluginLoadException("Stored plugin artifact is required");
            boolean belongsToScan = scanResult.plugins().stream().anyMatch(candidate ->
                candidate.sha256().equals(storedArtifact.sha256())
                    && candidate.manifest().equals(storedArtifact.manifest())
                    && candidate.providerClass().equals(storedArtifact.providerClass()));
            if (!belongsToScan)
                throw new PluginLoadException("Stored plugin metadata was not produced by this staged scan");
            PluginArtifactStore.StoredArtifact verified = artifactStore.verify(storedArtifact.sha256() + ".jar");
            if (!verified.path().equals(storedArtifact.path().toAbsolutePath().normalize()))
                throw new PluginLoadException("Stored plugin path does not match its content address");
            return loader.load(storedArtifact, context);
        }

        private void requireScannedArtifact(PluginArtifact artifact) {
            if (artifact == null || scanResult.plugins().stream().noneMatch(candidate -> candidate.equals(artifact)))
                throw new PluginLoadException("Plugin artifact was not produced by this staged scan");
        }

        public synchronized LoadedPlugin load(PluginArtifact artifact, PluginContext context) {
            ensureOpen();
            requireScannedArtifact(artifact);
            Path stagedDirectory = staged.directory();
            if (!artifact.path().toAbsolutePath().normalize().getParent().equals(stagedDirectory)) {
                throw new PluginLoadException("Plugin artifact is outside its immutable staging directory");
            }
            PluginArtifactStager.StagedPluginSet.Lease lease = staged.retain();
            try {
                return loader.load(artifact, context, lease);
            } catch (RuntimeException | LinkageError failure) {
                try { lease.close(); } catch (RuntimeException releaseFailure) { failure.addSuppressed(releaseFailure); }
                throw failure;
            }
        }

        private void ensureOpen() {
            if (closed) throw new IllegalStateException("Scanned plugin set is closed");
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            staged.close();
            closed = true;
        }
    }
}
