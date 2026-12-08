package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.PluginContext;
import java.nio.file.Path;
import java.util.List;

/**
 * Enforces the only supported path from an uploaded plugin directory to
 * metadata scanning and provider loading: immutable staged bytes.
 */
public final class PluginArtifactPipeline {
    private final PluginArtifactStager stager;
    private final PluginScanner scanner;
    private final PluginProviderLoader loader;

    public PluginArtifactPipeline(Path stagingRoot, ObjectMapper mapper) {
        this(new PluginArtifactStager(stagingRoot), new PluginScanner(mapper), new PluginProviderLoader());
    }

    PluginArtifactPipeline(PluginArtifactStager stager, PluginScanner scanner, PluginProviderLoader loader) {
        this.stager = stager;
        this.scanner = scanner;
        this.loader = loader;
    }

    public ScannedPluginSet scan(Path sourceDirectory, String frameworkApiVersion) {
        PluginArtifactStager.StagedPluginSet staged = stager.stage(sourceDirectory);
        try {
            PluginScanResult result = scanner.scan(staged.directory(), frameworkApiVersion);
            return new ScannedPluginSet(staged, result, loader);
        } catch (RuntimeException failure) {
            try {
                staged.close();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    public static final class ScannedPluginSet implements AutoCloseable {
        private final PluginArtifactStager.StagedPluginSet staged;
        private final PluginScanResult scanResult;
        private final PluginProviderLoader loader;
        private boolean closed;

        private ScannedPluginSet(PluginArtifactStager.StagedPluginSet staged, PluginScanResult scanResult,
                                 PluginProviderLoader loader) {
            this.staged = staged;
            this.scanResult = scanResult;
            this.loader = loader;
        }

        public List<PluginArtifact> plugins() {
            ensureOpen();
            return scanResult.plugins();
        }

        public synchronized LoadedPlugin load(PluginArtifact artifact, PluginContext context) {
            ensureOpen();
            if (artifact == null || scanResult.plugins().stream().noneMatch(candidate -> candidate.equals(artifact))) {
                throw new PluginLoadException("Plugin artifact was not produced by this staged scan");
            }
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
