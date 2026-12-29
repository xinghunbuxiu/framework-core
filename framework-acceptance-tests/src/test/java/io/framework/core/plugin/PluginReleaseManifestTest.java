package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginManifest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginReleaseManifestTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @TempDir Path directory;

    @Test
    void verifyIfPresentIsNoOpWhenManifestAbsent() throws Exception {
        Path root = directory.resolve("release-root");
        Files.createDirectories(root);
        writeArtifact(root, "base.jar", manifest("io.example.base", "1.0.0", "demo.base.run"));
        List<PluginArtifact> scanned =
                new PluginScanner(mapper).scan(root, "0.1.0-SNAPSHOT").plugins();
        assertThatCode(
                        () ->
                                PluginReleaseManifest.verifyIfPresent(
                                        root, "0.1.0-SNAPSHOT", scanned, mapper))
                .doesNotThrowAnyException();
    }

    @Test
    void verifyFailsClosedOnShaDrift() throws Exception {
        Path root = directory.resolve("release-root");
        Files.createDirectories(root);
        writeArtifact(root, "base.jar", manifest("io.example.base", "1.0.0", "demo.base.run"));
        List<PluginArtifact> scanned =
                new PluginScanner(mapper).scan(root, "0.1.0-SNAPSHOT").plugins();
        PluginReleaseManifest.write(
                root, PluginReleaseManifest.fromArtifacts("0.1.0-SNAPSHOT", scanned), mapper);

        PluginReleaseManifest.Document tampered =
                new PluginReleaseManifest.Document(
                        PluginReleaseManifest.SCHEMA_VERSION,
                        "0.1.0-SNAPSHOT",
                        List.of(
                                new PluginReleaseManifest.PluginEntry(
                                        "io.example.base",
                                        "1.0.0",
                                        "base.jar",
                                        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")));
        PluginReleaseManifest.write(root, tampered, mapper);

        assertThatThrownBy(
                        () ->
                                PluginReleaseManifest.verifyIfPresent(
                                        root, "0.1.0-SNAPSHOT", scanned, mapper))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("entry mismatch");
    }

    @Test
    void ciVerifyRequiresManifestFile() throws Exception {
        Path root = directory.resolve("release-root");
        Files.createDirectories(root);
        writeArtifact(root, "base.jar", manifest("io.example.base", "1.0.0", "demo.base.run"));
        List<PluginArtifact> scanned =
                new PluginScanner(mapper).scan(root, "0.1.0-SNAPSHOT").plugins();
        assertThatCode(
                        () ->
                                PluginReleaseManifest.verifyIfPresent(
                                        root, "0.1.0-SNAPSHOT", scanned, mapper))
                .doesNotThrowAnyException();
        assertThat(PluginReleaseManifest.pathIn(root)).doesNotExist();
    }

    @Test
    void emptySelectionWritesEmptyManifest() throws Exception {
        Path catalog = directory.resolve("catalog");
        Path target = directory.resolve("release-root");
        Files.createDirectories(catalog);
        writeArtifact(catalog, "base.jar", manifest("io.example.base", "1.0.0", "demo.base.run"));

        new SelectiveReleaseAssembler(mapper)
                .assemble(catalog, target, List.of(), "0.1.0-SNAPSHOT");

        PluginReleaseManifest.Document document = PluginReleaseManifest.read(target, mapper);
        assertThat(document.plugins()).isEmpty();
        assertThat(document.frameworkApiVersion()).isEqualTo("0.1.0-SNAPSHOT");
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
