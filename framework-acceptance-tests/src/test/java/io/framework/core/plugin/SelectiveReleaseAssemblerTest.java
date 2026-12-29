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
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SelectiveReleaseAssemblerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final SelectiveReleaseAssembler assembler = new SelectiveReleaseAssembler(mapper);

    @TempDir Path directory;

    @Test
    void copiesSelectedClosureAndVerifiesTargetScan() throws Exception {
        Path catalog = directory.resolve("catalog");
        Path target = directory.resolve("release-root");
        Files.createDirectories(catalog);
        writeArtifact(
                catalog,
                "base.jar",
                manifest("io.example.base", "1.0.0", List.of(), "demo.base.run"));
        writeArtifact(
                catalog,
                "top.jar",
                manifest(
                        "io.example.top",
                        "1.0.0",
                        List.of(
                                new PluginManifest.PluginDependency(
                                        "io.example.base", "1.0.0", "2.0.0")),
                        "demo.top.run"));
        writeArtifact(
                catalog,
                "extra.jar",
                manifest("io.example.extra", "1.0.0", List.of(), "demo.extra.run"));

        SelectiveReleasePlanner.Plan plan =
                assembler.assemble(catalog, target, List.of("io.example.top"), "0.1.0-SNAPSHOT");

        assertThat(plan.pluginIds()).containsExactly("io.example.base", "io.example.top");
        assertThat(Files.exists(target.resolve("base.jar"))).isTrue();
        assertThat(Files.exists(target.resolve("top.jar"))).isTrue();
        assertThat(Files.exists(target.resolve("extra.jar"))).isFalse();
        assertThat(new PluginScanner(mapper).scan(target, "0.1.0-SNAPSHOT").plugins())
                .extracting(p -> p.manifest().pluginId())
                .containsExactly("io.example.base", "io.example.top");

        PluginReleaseManifest.Document document = PluginReleaseManifest.read(target, mapper);
        assertThat(document.frameworkApiVersion()).isEqualTo("0.1.0-SNAPSHOT");
        assertThat(document.plugins())
                .extracting(PluginReleaseManifest.PluginEntry::pluginId)
                .containsExactly("io.example.base", "io.example.top");
        PluginReleaseManifest.verifyIfPresent(
                target,
                "0.1.0-SNAPSHOT",
                new PluginScanner(mapper).scan(target, "0.1.0-SNAPSHOT").plugins(),
                mapper);
    }

    @Test
    void acceptsIndependentPluginsWhenScanOrderDiffersFromSelection() throws Exception {
        Path catalog = directory.resolve("catalog");
        Path target = directory.resolve("release-root");
        Files.createDirectories(catalog);
        writeArtifact(
                catalog,
                "zeta.jar",
                manifest("io.example.zeta", "1.0.0", List.of(), "demo.zeta.run"));
        writeArtifact(
                catalog,
                "alpha.jar",
                manifest("io.example.alpha", "1.0.0", List.of(), "demo.alpha.run"));

        SelectiveReleasePlanner.Plan plan =
                assembler.assemble(
                        catalog,
                        target,
                        List.of("io.example.zeta", "io.example.alpha"),
                        "0.1.0-SNAPSHOT");

        assertThat(plan.pluginIds()).containsExactly("io.example.zeta", "io.example.alpha");
        PluginReleaseManifest.Document document = PluginReleaseManifest.read(target, mapper);
        assertThat(document.plugins())
                .extracting(PluginReleaseManifest.PluginEntry::pluginId)
                .containsExactly("io.example.alpha", "io.example.zeta");
    }

    @Test
    void failsClosedWhenSelectionMissingFromCatalog() throws Exception {
        Path catalog = directory.resolve("catalog");
        Path target = directory.resolve("release-root");
        Files.createDirectories(catalog);
        writeArtifact(
                catalog,
                "base.jar",
                manifest("io.example.base", "1.0.0", List.of(), "demo.base.run"));

        assertThatThrownBy(
                        () ->
                                assembler.assemble(
                                        catalog,
                                        target,
                                        List.of("io.example.missing"),
                                        "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("not in the catalog");
        assertThat(Files.exists(target)).isFalse();
    }

    private PluginManifest manifest(
            String pluginId,
            String pluginVersion,
            List<PluginManifest.PluginDependency> dependencies,
            String action) {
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
                dependencies,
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
