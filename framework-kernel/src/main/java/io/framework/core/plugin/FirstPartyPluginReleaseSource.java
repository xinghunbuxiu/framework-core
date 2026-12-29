package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.List;
import java.util.Objects;

/**
 * Server-controlled directory of trusted first-party plugin releases. Gate callers never supply
 * this path; the deployment configures it once.
 */
public final class FirstPartyPluginReleaseSource {
    private final Path releaseRoot;
    private final PluginArtifactPipeline pipeline;
    private final String frameworkApiVersion;
    private final ObjectMapper mapper;
    private final PublisherTrustKeySource trustKeys;
    private final boolean requirePublisherSignature;

    public FirstPartyPluginReleaseSource(
            Path releaseRoot, PluginArtifactPipeline pipeline, String frameworkApiVersion) {
        this(
                releaseRoot,
                pipeline,
                frameworkApiVersion,
                new ObjectMapper(),
                PublisherTrustKeySource.of(List.of()),
                false);
    }

    public FirstPartyPluginReleaseSource(
            Path releaseRoot,
            PluginArtifactPipeline pipeline,
            String frameworkApiVersion,
            List<PublicKey> trustedPublisherKeys,
            boolean requirePublisherSignature) {
        this(
                releaseRoot,
                pipeline,
                frameworkApiVersion,
                new ObjectMapper(),
                PublisherTrustKeySource.of(trustedPublisherKeys),
                requirePublisherSignature);
    }

    public FirstPartyPluginReleaseSource(
            Path releaseRoot,
            PluginArtifactPipeline pipeline,
            String frameworkApiVersion,
            PublisherTrustKeySource trustKeys,
            boolean requirePublisherSignature) {
        this(
                releaseRoot,
                pipeline,
                frameworkApiVersion,
                new ObjectMapper(),
                trustKeys,
                requirePublisherSignature);
    }

    FirstPartyPluginReleaseSource(
            Path releaseRoot,
            PluginArtifactPipeline pipeline,
            String frameworkApiVersion,
            ObjectMapper mapper) {
        this(
                releaseRoot,
                pipeline,
                frameworkApiVersion,
                mapper,
                PublisherTrustKeySource.of(List.of()),
                false);
    }

    FirstPartyPluginReleaseSource(
            Path releaseRoot,
            PluginArtifactPipeline pipeline,
            String frameworkApiVersion,
            ObjectMapper mapper,
            List<PublicKey> trustedPublisherKeys,
            boolean requirePublisherSignature) {
        this(
                releaseRoot,
                pipeline,
                frameworkApiVersion,
                mapper,
                PublisherTrustKeySource.of(trustedPublisherKeys),
                requirePublisherSignature);
    }

    FirstPartyPluginReleaseSource(
            Path releaseRoot,
            PluginArtifactPipeline pipeline,
            String frameworkApiVersion,
            ObjectMapper mapper,
            PublisherTrustKeySource trustKeys,
            boolean requirePublisherSignature) {
        if (releaseRoot == null)
            throw new IllegalArgumentException("Plugin release root is required");
        if (pipeline == null)
            throw new IllegalArgumentException("Plugin artifact pipeline is required");
        if (frameworkApiVersion == null || frameworkApiVersion.isBlank())
            throw new IllegalArgumentException("framework API version is required");
        Path normalized = releaseRoot.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized) || !Files.isDirectory(normalized))
            throw new IllegalArgumentException(
                    "Plugin release root must be an existing directory: " + normalized);
        this.releaseRoot = normalized;
        this.pipeline = pipeline;
        this.frameworkApiVersion = frameworkApiVersion;
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.trustKeys = Objects.requireNonNull(trustKeys, "trustKeys");
        this.requirePublisherSignature = requirePublisherSignature;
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
     * Lists every verified first-party release under the configured root. Digests are exposed;
     * filesystem paths are not.
     */
    public List<ReleaseDescriptor> listReleases() {
        try (PluginArtifactPipeline.ScannedPluginSet scanned =
                pipeline.scan(releaseRoot, frameworkApiVersion)) {
            PluginReleaseManifest.verifyIfPresent(
                    releaseRoot, frameworkApiVersion, scanned.plugins(), mapper);
            PluginReleaseManifestSignature.verifyIfPresent(
                    releaseRoot, trustKeys.activePublicKeys(), requirePublisherSignature);
            return scanned.plugins().stream()
                    .map(
                            plugin ->
                                    new ReleaseDescriptor(
                                            plugin.manifest().pluginId(),
                                            plugin.manifest().pluginVersion(),
                                            plugin.sha256()))
                    .toList();
        }
    }

    public PluginArtifactPipeline.ScannedPluginSet openScan() {
        PluginArtifactPipeline.ScannedPluginSet scanned =
                pipeline.scan(releaseRoot, frameworkApiVersion);
        try {
            PluginReleaseManifest.verifyIfPresent(
                    releaseRoot, frameworkApiVersion, scanned.plugins(), mapper);
            PluginReleaseManifestSignature.verifyIfPresent(
                    releaseRoot, trustKeys.activePublicKeys(), requirePublisherSignature);
            return scanned;
        } catch (RuntimeException failure) {
            try {
                scanned.close();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    public PluginArtifact requireRelease(
            PluginArtifactPipeline.ScannedPluginSet scanned,
            String pluginId,
            String pluginVersion) {
        if (scanned == null) throw new IllegalArgumentException("Scanned plugin set is required");
        if (pluginId == null
                || pluginId.isBlank()
                || pluginVersion == null
                || pluginVersion.isBlank())
            throw new IllegalArgumentException("pluginId and pluginVersion are required");
        List<PluginArtifact> matches =
                scanned.plugins().stream()
                        .filter(
                                plugin ->
                                        pluginId.equals(plugin.manifest().pluginId())
                                                && pluginVersion.equals(
                                                        plugin.manifest().pluginVersion()))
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
