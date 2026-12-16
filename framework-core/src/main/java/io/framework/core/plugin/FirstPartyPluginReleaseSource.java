package io.framework.core.plugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Server-controlled directory of trusted first-party plugin releases.
 * Gate callers never supply this path; the deployment configures it once.
 */
public final class FirstPartyPluginReleaseSource {
    private final Path releaseRoot;
    private final PluginArtifactPipeline pipeline;
    private final String frameworkApiVersion;

    public FirstPartyPluginReleaseSource(Path releaseRoot, PluginArtifactPipeline pipeline,
                                         String frameworkApiVersion) {
        if (releaseRoot == null)
            throw new IllegalArgumentException("Plugin release root is required");
        if (pipeline == null)
            throw new IllegalArgumentException("Plugin artifact pipeline is required");
        if (frameworkApiVersion == null || frameworkApiVersion.isBlank())
            throw new IllegalArgumentException("framework API version is required");
        Path normalized = releaseRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalized))
            throw new IllegalArgumentException("Plugin release root must be an existing directory: " + normalized);
        this.releaseRoot = normalized;
        this.pipeline = pipeline;
        this.frameworkApiVersion = frameworkApiVersion;
    }

    public Path releaseRoot() {
        return releaseRoot;
    }

    public String frameworkApiVersion() {
        return frameworkApiVersion;
    }

    public PluginArtifactPipeline pipeline() {
        return pipeline;
    }

    /**
     * Lists every verified first-party release under the configured root.
     * Digests are exposed; filesystem paths are not.
     */
    public List<ReleaseDescriptor> listReleases() {
        try (PluginArtifactPipeline.ScannedPluginSet scanned =
                 pipeline.scan(releaseRoot, frameworkApiVersion)) {
            return scanned.plugins().stream()
                .map(plugin -> new ReleaseDescriptor(
                    plugin.manifest().pluginId(),
                    plugin.manifest().pluginVersion(),
                    plugin.sha256()))
                .toList();
        }
    }

    public PluginArtifactPipeline.ScannedPluginSet openScan() {
        return pipeline.scan(releaseRoot, frameworkApiVersion);
    }

    public PluginArtifact requireRelease(PluginArtifactPipeline.ScannedPluginSet scanned,
                                         String pluginId, String pluginVersion) {
        if (scanned == null)
            throw new IllegalArgumentException("Scanned plugin set is required");
        if (pluginId == null || pluginId.isBlank() || pluginVersion == null || pluginVersion.isBlank())
            throw new IllegalArgumentException("pluginId and pluginVersion are required");
        List<PluginArtifact> matches = scanned.plugins().stream()
            .filter(plugin -> pluginId.equals(plugin.manifest().pluginId())
                && pluginVersion.equals(plugin.manifest().pluginVersion()))
            .toList();
        if (matches.isEmpty())
            throw new IllegalArgumentException(
                "No first-party release for " + pluginId + "@" + pluginVersion);
        if (matches.size() > 1)
            throw new PluginInstallationService.PluginInstallationConflictException(
                "Multiple first-party releases match " + pluginId + "@" + pluginVersion);
        return matches.get(0);
    }

    public record ReleaseDescriptor(String pluginId, String pluginVersion, String artifactSha256) {
        public ReleaseDescriptor {
            Objects.requireNonNull(pluginId, "pluginId");
            Objects.requireNonNull(pluginVersion, "pluginVersion");
            Objects.requireNonNull(artifactSha256, "artifactSha256");
        }
    }
}
