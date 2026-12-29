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

class SelectiveReleasePlannerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final SelectiveReleasePlanner planner = new SelectiveReleasePlanner();

    @TempDir Path directory;

    @Test
    void expandsTransitiveDependenciesInOrder() throws Exception {
        writeArtifact("base.jar", manifest("io.example.base", "1.2.0", List.of(), "demo.base.run"));
        writeArtifact(
                "mid.jar",
                manifest(
                        "io.example.mid",
                        "1.0.0",
                        List.of(
                                new PluginManifest.PluginDependency(
                                        "io.example.base", "1.0.0", "2.0.0")),
                        "demo.mid.run"));
        writeArtifact(
                "top.jar",
                manifest(
                        "io.example.top",
                        "1.0.0",
                        List.of(
                                new PluginManifest.PluginDependency(
                                        "io.example.mid", "1.0.0", "2.0.0")),
                        "demo.top.run"));
        writeArtifact(
                "extra.jar", manifest("io.example.extra", "1.0.0", List.of(), "demo.extra.run"));

        PluginScanResult catalog = new PluginScanner(mapper).scan(directory, "0.1.0-SNAPSHOT");
        SelectiveReleasePlanner.Plan plan =
                planner.plan(catalog.plugins(), List.of("io.example.top"));

        assertThat(plan.pluginIds())
                .containsExactly("io.example.base", "io.example.mid", "io.example.top");
    }

    @Test
    void failsClosedWhenSelectedPluginMissingFromCatalog() throws Exception {
        writeArtifact("base.jar", manifest("io.example.base", "1.0.0", List.of(), "demo.base.run"));
        PluginScanResult catalog = new PluginScanner(mapper).scan(directory, "0.1.0-SNAPSHOT");

        assertThatThrownBy(() -> planner.plan(catalog.plugins(), List.of("io.example.missing")))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("not in the catalog");
    }

    @Test
    void failsClosedWhenDependencyVersionIncompatible() throws Exception {
        writeArtifact("base.jar", manifest("io.example.base", "0.9.0", List.of(), "demo.base.run"));
        writeArtifact(
                "top.jar",
                manifest(
                        "io.example.top",
                        "1.0.0",
                        List.of(
                                new PluginManifest.PluginDependency(
                                        "io.example.base", "1.0.0", "2.0.0")),
                        "demo.top.run"));
        // Full catalog scan already fails; planner is tested with a partial synthetic set.
        PluginArtifact base =
                new PluginArtifact(
                        directory.resolve("base.jar"),
                        "a".repeat(64),
                        manifest("io.example.base", "0.9.0", List.of(), "demo.base.run"),
                        "io.example.MissingProvider");
        PluginArtifact top =
                new PluginArtifact(
                        directory.resolve("top.jar"),
                        "b".repeat(64),
                        manifest(
                                "io.example.top",
                                "1.0.0",
                                List.of(
                                        new PluginManifest.PluginDependency(
                                                "io.example.base", "1.0.0", "2.0.0")),
                                "demo.top.run"),
                        "io.example.MissingProvider");

        assertThatThrownBy(() -> planner.plan(List.of(base, top), List.of("io.example.top")))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("incompatible");
    }

    @Test
    void emptySelectionYieldsEmptyPlan() throws Exception {
        writeArtifact("base.jar", manifest("io.example.base", "1.0.0", List.of(), "demo.base.run"));
        PluginScanResult catalog = new PluginScanner(mapper).scan(directory, "0.1.0-SNAPSHOT");
        assertThat(planner.plan(catalog.plugins(), List.of()).pluginIds()).isEmpty();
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

    private void writeArtifact(String fileName, PluginManifest manifest) throws Exception {
        Path artifact = directory.resolve(fileName);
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
                directory.resolve(fileName + ".sha256"),
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(Files.readAllBytes(artifact))),
                StandardCharsets.US_ASCII);
    }
}
