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
 * Enforces the only supported path from an uploaded plugin directory to metadata scanning and
 * provider loading: immutable staged bytes.
 */
public final class PluginArtifactPipeline {

    private final PluginArtifactStager stager;

    private final PluginScanner scanner;

    private final PluginProviderLoader loader;

    private final PluginArtifactStore artifactStore;

    private final Path artifactStoreRoot;

    public PluginArtifactPipeline(Path stagingRoot, Path artifactStoreRoot, ObjectMapper mapper) {
        this(
                new PluginArtifactStager(stagingRoot),
                new PluginScanner(mapper),
                new PluginProviderLoader(),
                new PluginArtifactStore(artifactStoreRoot),
                artifactStoreRoot.toAbsolutePath().normalize());
    }

    PluginArtifactPipeline(
            PluginArtifactStager stager,
            PluginScanner scanner,
            PluginProviderLoader loader,
            PluginArtifactStore artifactStore) {
        this(stager, scanner, loader, artifactStore, null);
    }

    private PluginArtifactPipeline(
            PluginArtifactStager stager,
            PluginScanner scanner,
            PluginProviderLoader loader,
            PluginArtifactStore artifactStore,
            Path artifactStoreRoot) {
        this.stager = stager;
        this.scanner = scanner;
        this.loader = loader;
        this.artifactStore = artifactStore;
        this.artifactStoreRoot = artifactStoreRoot;
    }

    public PluginArtifactStore artifactStore() {
        return artifactStore;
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
     * Scans all durable plugin artifacts as one dependency graph before recovery. This preserves
     * dependency validation and topological load order.
     */
    public StoredScannedPluginSet scanStoredArtifacts(
            List<StoredPluginReference> references, String frameworkApiVersion) {
        if (artifactStoreRoot == null)
            throw new IllegalStateException(
                    "Stored-artifact recovery requires a configured artifact store root");
        if (references == null
                || references.isEmpty()
                || frameworkApiVersion == null
                || frameworkApiVersion.isBlank())
            throw new IllegalArgumentException(
                    "Stored plugin references and framework API version are required");
        java.util.Map<String, StoredPluginReference> expected = new java.util.LinkedHashMap<>();
        java.util.Map<String, PluginArtifactStore.StoredArtifact> storedByDigest =
                new java.util.HashMap<>();
        for (StoredPluginReference reference : references) {
            requireStoredReference(reference);
            if (expected.putIfAbsent(reference.pluginId(), reference) != null)
                throw new IllegalArgumentException("Duplicate durable plugin ID");
            var stored = artifactStore.verify(reference.artifactKey());
            if (!stored.sha256().equals(reference.artifactSha256()))
                throw new PluginLoadException(
                        "Stored artifact digest differs from installation metadata");
            storedByDigest.put(stored.sha256(), stored);
        }
        Path recoverySource = null;
        ScannedPluginSet scanned = null;
        try {
            recoverySource = Files.createTempDirectory(artifactStoreRoot, ".recovery-");
            int index = 0;
            for (var stored : storedByDigest.values()) {
                String fileName = "plugin-" + index++ + ".jar";
                Files.copy(
                        stored.path(),
                        recoverySource.resolve(fileName),
                        StandardCopyOption.COPY_ATTRIBUTES);
                Files.writeString(
                        recoverySource.resolve(fileName + ".sha256"),
                        stored.sha256(),
                        StandardCharsets.US_ASCII);
            }
            scanned = scan(recoverySource, frameworkApiVersion);
            if (scanned.plugins().size() != expected.size())
                throw new PluginLoadException(
                        "Durable artifact set does not match active installation records");
            java.util.Map<String, PluginArtifact> durableByPluginId =
                    new java.util.LinkedHashMap<>();
            for (PluginArtifact discovered : scanned.plugins()) {
                StoredPluginReference reference = expected.get(discovered.manifest().pluginId());
                if (reference == null
                        || !reference.pluginVersion().equals(discovered.manifest().pluginVersion())
                        || !reference.artifactSha256().equals(discovered.sha256()))
                    throw new PluginLoadException(
                            "Scanned durable artifact does not match its installation record");
                PluginArtifactStore.StoredArtifact stored = storedByDigest.get(discovered.sha256());
                durableByPluginId.put(
                        discovered.manifest().pluginId(),
                        new PluginArtifact(
                                stored.path(),
                                stored.sha256(),
                                discovered.manifest(),
                                discovered.providerClass()));
            }
            if (!durableByPluginId.keySet().equals(expected.keySet()))
                throw new PluginLoadException(
                        "Not every active installation has a verified stored artifact");
            return new StoredScannedPluginSet(
                    scanned,
                    scanned.plugins().stream()
                            .map(plugin -> durableByPluginId.get(plugin.manifest().pluginId()))
                            .toList(),
                    recoverySource);
        } catch (RuntimeException | LinkageError failure) {
            closeFailedRecovery(scanned, recoverySource, failure);
            throw failure;
        } catch (IOException failure) {
            PluginLoadException wrapped =
                    new PluginLoadException(
                            "Cannot prepare durable plugin artifacts for recovery", failure);
            closeFailedRecovery(scanned, recoverySource, wrapped);
            throw wrapped;
        }
    }

    private void cleanupRecoverySource(Path source, Throwable failure) {
        if (source == null) return;
        try {
            List<Path> paths;
            try (var stream = Files.walk(source)) {
                paths = stream.sorted(java.util.Comparator.reverseOrder()).toList();
            }
            for (Path path : paths) {
                if (!path.toFile().setWritable(true, true))
                    throw new IOException(
                            "Cannot make recovery path writable for deletion: " + path);
                Files.deleteIfExists(path);
            }
        } catch (IOException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    public record StoredPluginReference(
            String pluginId, String pluginVersion, String artifactSha256, String artifactKey) {}

    public static final class StoredScannedPluginSet implements AutoCloseable {

        private final ScannedPluginSet scanned;

        private final List<PluginArtifact> plugins;

        private final Path recoverySource;

        private boolean closed;

        private StoredScannedPluginSet(
                ScannedPluginSet scanned, List<PluginArtifact> plugins, Path recoverySource) {
            this.scanned = scanned;
            this.plugins = List.copyOf(plugins);
            this.recoverySource = recoverySource;
        }

        public synchronized List<PluginArtifact> plugins() {
            ensureOpen();
            return plugins;
        }

        public synchronized LoadedPlugin load(String pluginId, PluginContext context) {
            ensureOpen();
            PluginArtifact artifact =
                    plugins.stream()
                            .filter(candidate -> candidate.manifest().pluginId().equals(pluginId))
                            .findFirst()
                            .orElseThrow(
                                    () ->
                                            new PluginLoadException(
                                                    "Plugin is not part of this verified recovery scan: "
                                                            + pluginId));
            return scanned.loadStored(artifact, context);
        }

        private void ensureOpen() {
            if (closed) throw new IllegalStateException("Stored plugin scan is closed");
        }

        @Override
        public synchronized void close() {
            if (closed) return;
            RuntimeException failure = null;
            try {
                scanned.close();
            } catch (RuntimeException closeFailure) {
                failure = closeFailure;
            }
            try {
                List<Path> paths;
                try (var stream = Files.walk(recoverySource)) {
                    paths = stream.sorted(java.util.Comparator.reverseOrder()).toList();
                }
                for (Path path : paths) {
                    if (!path.toFile().setWritable(true, true))
                        throw new IOException(
                                "Cannot make recovery path writable for deletion: " + path);
                    Files.deleteIfExists(path);
                }
            } catch (IOException cleanupFailure) {
                if (failure == null)
                    failure =
                            new PluginLoadException(
                                    "Cannot clean durable recovery workspace", cleanupFailure);
                else failure.addSuppressed(cleanupFailure);
            }
            closed = true;
            if (failure != null) throw failure;
        }
    }

    public static final class ScannedPluginSet implements AutoCloseable {

        private final PluginArtifactStager.StagedPluginSet staged;

        private final PluginScanResult scanResult;

        private final PluginProviderLoader loader;

        private final PluginArtifactStore artifactStore;

        private boolean closed;

        private ScannedPluginSet(
                PluginArtifactStager.StagedPluginSet staged,
                PluginScanResult scanResult,
                PluginProviderLoader loader,
                PluginArtifactStore artifactStore) {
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
            PluginArtifactStore.StoredArtifact stored =
                    artifactStore.put(artifact.path(), artifact.sha256());
            return new PluginArtifact(
                    stored.path(), stored.sha256(), artifact.manifest(), artifact.providerClass());
        }

        public synchronized LoadedPlugin loadStored(
                PluginArtifact storedArtifact, PluginContext context) {
            ensureOpen();
            if (storedArtifact == null)
                throw new PluginLoadException("Stored plugin artifact is required");
            boolean belongsToScan =
                    scanResult.plugins().stream()
                            .anyMatch(
                                    candidate ->
                                            candidate.sha256().equals(storedArtifact.sha256())
                                                    && candidate
                                                            .manifest()
                                                            .equals(storedArtifact.manifest())
                                                    && candidate
                                                            .providerClass()
                                                            .equals(
                                                                    storedArtifact
                                                                            .providerClass()));
            if (!belongsToScan)
                throw new PluginLoadException(
                        "Stored plugin metadata was not produced by this staged scan");
            PluginArtifactStore.StoredArtifact verified =
                    artifactStore.verify(storedArtifact.sha256() + ".jar");
            if (!verified.path().equals(storedArtifact.path().toAbsolutePath().normalize()))
                throw new PluginLoadException(
                        "Stored plugin path does not match its content address");
            return loader.load(storedArtifact, context);
        }

        private void requireScannedArtifact(PluginArtifact artifact) {
            if (artifact == null
                    || scanResult.plugins().stream()
                            .noneMatch(candidate -> candidate.equals(artifact)))
                throw new PluginLoadException(
                        "Plugin artifact was not produced by this staged scan");
        }

        public synchronized LoadedPlugin load(PluginArtifact artifact, PluginContext context) {
            ensureOpen();
            requireScannedArtifact(artifact);
            Path stagedDirectory = staged.directory();
            if (!stagedDirectory.equals(artifact.path().toAbsolutePath().normalize().getParent())) {
                throw new PluginLoadException(
                        "Plugin artifact is outside its immutable staging directory");
            }
            PluginArtifactStager.StagedPluginSet.Lease lease = staged.retain();
            try {
                return loader.load(artifact, context, lease);
            } catch (RuntimeException | LinkageError failure) {
                try {
                    lease.close();
                } catch (RuntimeException releaseFailure) {
                    failure.addSuppressed(releaseFailure);
                }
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

    private void requireStoredReference(StoredPluginReference reference) {
        if (reference == null
                || reference.pluginId() == null
                || reference.pluginId().isBlank()
                || reference.pluginVersion() == null
                || reference.pluginVersion().isBlank()
                || reference.artifactSha256() == null
                || !reference.artifactSha256().matches("[0-9a-f]{64}")
                || reference.artifactKey() == null
                || !reference.artifactKey().equals(reference.artifactSha256() + ".jar"))
            throw new IllegalArgumentException("Invalid durable plugin installation reference");
    }

    private void closeFailedRecovery(
            ScannedPluginSet scanned, Path recoverySource, Throwable failure) {
        if (scanned != null) {
            try {
                scanned.close();
            } catch (RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
        }
        cleanupRecoverySource(recoverySource, failure);
    }
}
