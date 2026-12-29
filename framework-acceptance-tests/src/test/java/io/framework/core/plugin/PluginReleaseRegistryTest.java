package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginManifest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginReleaseRegistryTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @TempDir Path directory;

    @Test
    void publishWritesImmutableReleaseIndexAndCurrent() throws Exception {
        Path source = preparedRoot();
        Path registry = directory.resolve("registry");
        var result =
                PluginReleaseRegistry.publish(
                        source,
                        registry,
                        "rel_1",
                        "0.1.0-SNAPSHOT",
                        List.of(),
                        false,
                        true,
                        mapper);

        assertThat(result.releaseId()).isEqualTo("rel_1");
        assertThat(result.currentUpdated()).isTrue();
        assertThat(Files.isDirectory(PluginReleaseRegistry.releasePath(registry, "rel_1")))
                .isTrue();
        assertThat(
                        Files.readString(
                                        PluginReleaseRegistry.currentPath(registry),
                                        StandardCharsets.UTF_8)
                                .trim())
                .isEqualTo("rel_1");

        PluginReleaseRegistry.IndexDocument index =
                PluginReleaseRegistry.readIndex(registry, mapper);
        assertThat(index.current()).isEqualTo("rel_1");
        assertThat(index.releases()).hasSize(1);
        assertThat(index.releases().get(0).pluginCount()).isEqualTo(1);
        assertThat(index.releases().get(0).signed()).isFalse();
        assertThat(index.releases().get(0).manifestSha256()).hasSize(64);
    }

    @Test
    void duplicateReleaseIdFailsClosed() throws Exception {
        Path source = preparedRoot();
        Path registry = directory.resolve("registry");
        PluginReleaseRegistry.publish(
                source, registry, "rel_dup", "0.1.0-SNAPSHOT", List.of(), false, true, mapper);
        assertThatThrownBy(
                        () ->
                                PluginReleaseRegistry.publish(
                                        source,
                                        registry,
                                        "rel_dup",
                                        "0.1.0-SNAPSHOT",
                                        List.of(),
                                        false,
                                        false,
                                        mapper))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("already published");
    }

    @Test
    void syncMirrorsCurrentReleaseToTarget() throws Exception {
        Path source = preparedRoot();
        Path registry = directory.resolve("registry");
        PluginReleaseRegistry.publish(
                source, registry, "rel_sync", "0.1.0-SNAPSHOT", List.of(), false, true, mapper);
        Path target = directory.resolve("core-release-root");
        PluginReleaseRegistry.syncToReleaseRoot(registry, target, null);
        assertThat(Files.isRegularFile(PluginReleaseManifest.pathIn(target))).isTrue();
        assertThat(new PluginScanner(mapper).scan(target, "0.1.0-SNAPSHOT").plugins())
                .extracting(p -> p.manifest().pluginId())
                .containsExactly("io.example.base");
        assertThat(
                        Files.exists(
                                target.resolveSibling(
                                        target.getFileName()
                                                + PluginReleaseRegistry.STAGING_SUFFIX)))
                .isFalse();
        assertThat(
                        Files.exists(
                                target.resolveSibling(
                                        target.getFileName()
                                                + PluginReleaseRegistry.PREVIOUS_SUFFIX)))
                .isFalse();
    }

    @Test
    void syncReplacesExistingTargetWithoutLeavingStagingOrPrevious() throws Exception {
        Path registry = directory.resolve("registry");
        PluginReleaseRegistry.publish(
                preparedRoot(),
                registry,
                "rel_a",
                "0.1.0-SNAPSHOT",
                List.of(),
                false,
                true,
                mapper);
        Path target = directory.resolve("live-root");
        PluginReleaseRegistry.syncToReleaseRoot(registry, target, "rel_a");
        Files.writeString(target.resolve("marker-a.txt"), "a", StandardCharsets.UTF_8);

        PluginReleaseRegistry.publish(
                preparedRoot(),
                registry,
                "rel_b",
                "0.1.0-SNAPSHOT",
                List.of(),
                false,
                true,
                mapper);
        PluginReleaseRegistry.syncToReleaseRoot(registry, target, "rel_b");

        assertThat(Files.exists(target.resolve("marker-a.txt"))).isFalse();
        assertThat(Files.isRegularFile(PluginReleaseManifest.pathIn(target))).isTrue();
        assertThat(
                        Files.readString(
                                        PluginReleaseRegistry.currentPath(registry),
                                        StandardCharsets.UTF_8)
                                .trim())
                .isEqualTo("rel_b");
        assertThat(
                        Files.exists(
                                target.resolveSibling(
                                        target.getFileName()
                                                + PluginReleaseRegistry.STAGING_SUFFIX)))
                .isFalse();
        assertThat(
                        Files.exists(
                                target.resolveSibling(
                                        target.getFileName()
                                                + PluginReleaseRegistry.PREVIOUS_SUFFIX)))
                .isFalse();
    }

    @Test
    void syncFailureLeavesExistingTargetIntact() throws Exception {
        Path registry = directory.resolve("registry");
        PluginReleaseRegistry.publish(
                preparedRoot(),
                registry,
                "rel_keep",
                "0.1.0-SNAPSHOT",
                List.of(),
                false,
                true,
                mapper);
        Path target = directory.resolve("keep-root");
        PluginReleaseRegistry.syncToReleaseRoot(registry, target, "rel_keep");
        Files.writeString(target.resolve("keep.txt"), "alive", StandardCharsets.UTF_8);

        assertThatThrownBy(
                        () ->
                                PluginReleaseRegistry.syncToReleaseRoot(
                                        registry, target, "missing_rel"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("Published release not found");
        assertThat(Files.readString(target.resolve("keep.txt"), StandardCharsets.UTF_8))
                .isEqualTo("alive");
        assertThat(
                        Files.exists(
                                target.resolveSibling(
                                        target.getFileName()
                                                + PluginReleaseRegistry.STAGING_SUFFIX)))
                .isFalse();
    }

    @Test
    void publishHonorsRequiredSignature() throws Exception {
        Path source = preparedRoot();
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        PluginReleaseManifestSignature.signAndWrite(source, pair.getPrivate());
        Path registry = directory.resolve("registry");
        var result =
                PluginReleaseRegistry.publish(
                        source,
                        registry,
                        "rel_signed",
                        "0.1.0-SNAPSHOT",
                        List.of(pair.getPublic()),
                        true,
                        true,
                        mapper);
        assertThat(result.entry().signed()).isTrue();
        assertThat(Files.isRegularFile(PluginReleaseManifestSignature.pathIn(result.releasePath())))
                .isTrue();
    }

    private Path preparedRoot() throws Exception {
        Path root = directory.resolve("release-root-" + System.nanoTime());
        Files.createDirectories(root);
        writeArtifact(root, "base.jar", manifest("io.example.base", "1.0.0", "demo.base.run"));
        List<PluginArtifact> scanned =
                new PluginScanner(mapper).scan(root, "0.1.0-SNAPSHOT").plugins();
        PluginReleaseManifest.write(
                root, PluginReleaseManifest.fromArtifacts("0.1.0-SNAPSHOT", scanned), mapper);
        return root;
    }

    private PluginManifest manifest(String pluginId, String pluginVersion, String action) {
        ObjectNode schema = mapper.createObjectNode().put("type", "object");
        var entry =
                new NodeManifest.Entry(
                        action,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        schema,
                        schema);
        var contribution =
                new PluginManifest.NodeContributionDescriptor(
                        "resource", "APP.example/RESOURCE", List.of(entry));
        return new PluginManifest(
                2,
                pluginId,
                pluginVersion,
                new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
                List.of(),
                List.of(),
                List.of(contribution));
    }

    private void writeArtifact(Path dir, String fileName, PluginManifest manifest)
            throws Exception {
        Path artifact = dir.resolve(fileName);
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(artifact))) {
            jar.putNextEntry(new JarEntry(PluginScanner.MANIFEST_ENTRY));
            jar.write(mapper.writeValueAsBytes(manifest));
            jar.closeEntry();
            jar.putNextEntry(new JarEntry(PluginScanner.README_ENTRY));
            jar.write("# Test\n".getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            jar.putNextEntry(new JarEntry(PluginScanner.AI_CONTRACT_ENTRY));
            jar.write("# AI\n".getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            jar.putNextEntry(new JarEntry(PluginScanner.PROVIDER_ENTRY));
            jar.write("io.example.MissingProvider\n".getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        Files.writeString(
                dir.resolve(fileName + ".sha256"),
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(Files.readAllBytes(artifact))),
                StandardCharsets.US_ASCII);
    }
}
