package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginManifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PluginArtifactPipelineTest {
    @TempDir Path directory;

    @Test
    void scansOnlyStagedCopyAndRetainsItUntilScannedSetCloses() throws Exception {
        Path source = Files.createDirectory(directory.resolve("source"));
        Path artifact = source.resolve("alpha.jar");
        writeArtifact(artifact);
        Files.writeString(source.resolve("alpha.jar.sha256"), sha256(artifact));

        var pipeline = new PluginArtifactPipeline(directory.resolve("staging"), directory.resolve("artifact-store"), new ObjectMapper());
        try (var scanned = pipeline.scan(source, "0.1.0-SNAPSHOT")) {
            assertThat(scanned.plugins()).hasSize(1);
            Path stagedArtifact = scanned.plugins().get(0).path();
            assertThat(stagedArtifact).isNotEqualTo(artifact);
            assertThat(stagedArtifact).startsWith(directory.resolve("staging"));

            Files.writeString(artifact, "source changed after staging");
            assertThat(stagedArtifact).exists();
            assertThat(scanned.plugins().get(0).sha256()).isEqualTo(sha256(stagedArtifact));
        }
        try (var children = Files.list(directory.resolve("staging"))) {
            assertThat(children).isEmpty();
        }
    }

    @Test
    void rejectsArtifactsNotOwnedByScannedSet() throws Exception {
        Path source = Files.createDirectory(directory.resolve("source"));
        writeArtifact(source.resolve("alpha.jar"));
        Files.writeString(source.resolve("alpha.jar.sha256"), sha256(source.resolve("alpha.jar")));

        var pipeline = new PluginArtifactPipeline(directory.resolve("staging"), directory.resolve("artifact-store"), new ObjectMapper());
        try (var scanned = pipeline.scan(source, "0.1.0-SNAPSHOT")) {
            PluginArtifact forged = new PluginArtifact(directory.resolve("other.jar"), "0".repeat(64),
                scanned.plugins().get(0).manifest(), scanned.plugins().get(0).providerClass());
            assertThatThrownBy(() -> scanned.load(forged, null))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageContaining("not produced by this staged scan");
        }
    }

    @Test
    void persistsScannedArtifactAndLoadsFromDurableContentAddress() throws Exception {
        Path source = Files.createDirectory(directory.resolve("durable-source"));
        Path artifact = source.resolve("alpha.jar");
        writeArtifact(artifact);
        Files.writeString(source.resolve("alpha.jar.sha256"), sha256(artifact));

        var pipeline = new PluginArtifactPipeline(directory.resolve("durable-staging"),
            directory.resolve("durable-store"), new ObjectMapper());
        PluginArtifact persisted;
        try (var scanned = pipeline.scan(source, "0.1.0-SNAPSHOT")) {
            persisted = scanned.persist(scanned.plugins().get(0));
            assertThat(persisted.path()).isEqualTo(directory.resolve("durable-store")
                .resolve(persisted.sha256() + ".jar"));
            assertThat(persisted.path()).exists();
            assertThat(Files.readAllBytes(persisted.path())).containsExactly(Files.readAllBytes(artifact));
        }
        assertThat(persisted.path()).exists();
        try (var storedFiles = Files.list(directory.resolve("durable-store"))) {
            assertThat(storedFiles.map(path -> path.getFileName().toString()).toList())
                .contains(persisted.sha256() + ".jar");
        }
    }

    private void writeArtifact(Path path) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode schema = mapper.createObjectNode().put("type", "object");
        var entry = new NodeManifest.Entry("demo.alpha.run", NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
            NodeManifest.Requirement.NOT_REQUIRED, schema, schema);
        var contribution = new PluginManifest.NodeContributionDescriptor("resource",
            "APP.example/RESOURCE", List.of(entry));
        PluginManifest manifest = new PluginManifest(1, "io.example.alpha", "1.0.0",
            new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"), List.of(), List.of(contribution));
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(path))) {
            add(jar, PluginScanner.MANIFEST_ENTRY, mapper.writeValueAsBytes(manifest));
            add(jar, PluginScanner.PROVIDER_ENTRY,
                "io.example.MissingProvider\n".getBytes(StandardCharsets.UTF_8));
        }
    }

    private void add(JarOutputStream jar, String name, byte[] bytes) throws Exception {
        jar.putNextEntry(new JarEntry(name));
        jar.write(bytes);
        jar.closeEntry();
    }

    private String sha256(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }
}
