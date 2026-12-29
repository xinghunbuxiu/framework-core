package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginManifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginScannerTest {
    @TempDir Path directory;

    private ObjectMapper mapper;
    private PluginScanner scanner;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper();
        scanner = new PluginScanner(mapper);
    }

    @Test
    void scansMetadataWithoutLoadingProviderClasses() throws Exception {
        writeArtifact(
                "alpha-1.0.0.jar",
                manifest("io.example.alpha", "1.0.0", List.of(), "demo.alpha.run"),
                true);

        PluginScanResult result = scanner.scan(directory, "0.1.0-SNAPSHOT");

        assertThat(result.plugins()).hasSize(1);
        assertThat(result.plugins().get(0).manifest().pluginId()).isEqualTo("io.example.alpha");
        assertThat(result.plugins().get(0).providerClass()).isEqualTo("io.example.MissingProvider");
    }

    @Test
    void retainsDeclaredServiceRequirementsAsUntrustedNeeds() throws Exception {
        var requirement = new PluginManifest.ServiceRequirement("framework.identity.read", "1.2.0");
        writeArtifact(
                "alpha-1.0.0.jar",
                manifest(
                        "io.example.alpha",
                        "1.0.0",
                        List.of(),
                        List.of(requirement),
                        "demo.alpha.run"),
                true);

        PluginScanResult result = scanner.scan(directory, "0.1.0-SNAPSHOT");

        assertThat(result.plugins().get(0).manifest().requiredServices())
                .containsExactly(requirement);
    }

    @Test
    void rejectsMalformedServiceRequirementIdentifiers() throws Exception {
        var requirement = new PluginManifest.ServiceRequirement("Framework.Identity", "1.2.0");
        writeArtifact(
                "alpha-1.0.0.jar",
                manifest(
                        "io.example.alpha",
                        "1.0.0",
                        List.of(),
                        List.of(requirement),
                        "demo.alpha.run"),
                true);

        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("Invalid plugin manifest");
    }

    @Test
    void rejectsDuplicateRequiredServices() throws Exception {
        var requirement = new PluginManifest.ServiceRequirement("framework.identity.read", "1.2.0");
        writeArtifact(
                "alpha-1.0.0.jar",
                manifest(
                        "io.example.alpha",
                        "1.0.0",
                        List.of(),
                        List.of(requirement, requirement),
                        "demo.alpha.run"),
                true);

        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("Duplicate required service");
    }

    @Test
    void rejectsChecksumMismatch() throws Exception {
        Path artifact =
                writeArtifact(
                        "alpha-1.0.0.jar",
                        manifest("io.example.alpha", "1.0.0", List.of(), "demo.alpha.run"),
                        true);
        Files.writeString(directory.resolve(artifact.getFileName() + ".sha256"), "0".repeat(64));

        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("SHA-256 mismatch");
    }

    @Test
    void rejectsSymbolicLinkArtifactBeforeReadingItsTarget() throws Exception {
        Path target = directory.resolve("outside-target.bin");
        Files.writeString(target, "not a plugin");
        Files.createSymbolicLink(directory.resolve("linked-plugin.jar"), target.getFileName());

        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("regular non-symbolic file");
    }

    @Test
    void rejectsMissingPackagedDocs() throws Exception {
        Path artifact = directory.resolve("alpha-1.0.0.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(artifact))) {
            addEntry(
                    jar,
                    PluginScanner.MANIFEST_ENTRY,
                    mapper.writeValueAsBytes(
                            manifest("io.example.alpha", "1.0.0", List.of(), "demo.alpha.run")));
            addEntry(
                    jar,
                    PluginScanner.PROVIDER_ENTRY,
                    "io.example.MissingProvider\n".getBytes(StandardCharsets.UTF_8));
        }
        Files.writeString(
                directory.resolve(artifact.getFileName() + ".sha256"),
                sha256(artifact),
                StandardCharsets.US_ASCII);

        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("Missing required packaged doc");
    }

    @Test
    void rejectsPackagedDocWhoseExpandedContentExceedsLimit() throws Exception {
        Path artifact = directory.resolve("oversized-doc.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(artifact))) {
            addEntry(
                    jar,
                    PluginScanner.MANIFEST_ENTRY,
                    mapper.writeValueAsBytes(
                            manifest(
                                    "io.example.oversized",
                                    "1.0.0",
                                    List.of(),
                                    "demo.oversized.run")));
            addEntry(
                    jar,
                    PluginScanner.README_ENTRY,
                    "a"
                            .repeat(PluginScanner.MAX_PACKAGED_DOC_BYTES + 1)
                            .getBytes(StandardCharsets.UTF_8));
            addEntry(
                    jar,
                    PluginScanner.AI_CONTRACT_ENTRY,
                    "# AI contract".getBytes(StandardCharsets.UTF_8));
            addEntry(
                    jar,
                    PluginScanner.PROVIDER_ENTRY,
                    "io.example.MissingProvider\n".getBytes(StandardCharsets.UTF_8));
        }
        Files.writeString(
                directory.resolve(artifact.getFileName() + ".sha256"),
                sha256(artifact),
                StandardCharsets.US_ASCII);

        assertThat(Files.size(artifact)).isLessThan(PluginScanner.MAX_PACKAGED_DOC_BYTES);
        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("packaged doc")
                .hasMessageContaining("exceeds");
    }

    @Test
    void rejectsFrameworkApiOutsideDeclaredRange() throws Exception {
        writeArtifact(
                "alpha-1.0.0.jar",
                manifest("io.example.alpha", "1.0.0", List.of(), "demo.alpha.run"),
                true);

        assertThatThrownBy(() -> scanner.scan(directory, "1.0.0"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("incompatible with framework-api");
    }

    @Test
    void rejectsMissingPluginDependency() throws Exception {
        var dependency = new PluginManifest.PluginDependency("io.example.base", "1.0.0", "2.0.0");
        writeArtifact(
                "alpha-1.0.0.jar",
                manifest("io.example.alpha", "1.0.0", List.of(dependency), "demo.alpha.run"),
                true);

        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("Missing plugin dependency io.example.base");
    }

    @Test
    void ordersDependenciesBeforeDependentPlugins() throws Exception {
        writeArtifact(
                "dependent-1.0.0.jar",
                manifest(
                        "io.example.dependent",
                        "1.0.0",
                        List.of(
                                new PluginManifest.PluginDependency(
                                        "io.example.base", "1.0.0", "2.0.0")),
                        "demo.dependent.run"),
                true);
        writeArtifact(
                "base-1.2.0.jar",
                manifest("io.example.base", "1.2.0", List.of(), "demo.base.run"),
                true);

        PluginScanResult result = scanner.scan(directory, "0.1.0-SNAPSHOT");

        assertThat(result.plugins())
                .extracting(p -> p.manifest().pluginId())
                .containsExactly("io.example.base", "io.example.dependent");
    }

    @Test
    void rejectsDuplicateActionsAcrossPlugins() throws Exception {
        writeArtifact(
                "alpha-1.0.0.jar",
                manifest("io.example.alpha", "1.0.0", List.of(), "demo.shared.run"),
                true);
        writeArtifact(
                "beta-1.0.0.jar",
                manifest("io.example.beta", "1.0.0", List.of(), "demo.shared.run"),
                true);

        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("declared by more than one plugin");
    }

    @Test
    void rejectsPackageWithoutProviderDeclaration() throws Exception {
        writeArtifact(
                "alpha-1.0.0.jar",
                manifest("io.example.alpha", "1.0.0", List.of(), "demo.alpha.run"),
                false);

        assertThatThrownBy(() -> scanner.scan(directory, "0.1.0-SNAPSHOT"))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("Missing ServiceLoader provider declaration");
    }

    @Test
    void acceptsAnEmptyPluginDirectory() {
        assertThat(scanner.scan(directory, "0.1.0-SNAPSHOT").plugins()).isEmpty();
    }

    private PluginManifest manifest(
            String pluginId,
            String pluginVersion,
            List<PluginManifest.PluginDependency> dependencies,
            String action) {
        return manifest(pluginId, pluginVersion, dependencies, List.of(), action);
    }

    private PluginManifest manifest(
            String pluginId,
            String pluginVersion,
            List<PluginManifest.PluginDependency> dependencies,
            List<PluginManifest.ServiceRequirement> requiredServices,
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
                requiredServices,
                List.of(contribution));
    }

    private Path writeArtifact(String fileName, PluginManifest manifest, boolean includeProvider)
            throws Exception {
        Path artifact = directory.resolve(fileName);
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(artifact))) {
            addEntry(jar, PluginScanner.MANIFEST_ENTRY, mapper.writeValueAsBytes(manifest));
            addEntry(
                    jar,
                    PluginScanner.README_ENTRY,
                    "# Test plugin\n\nHuman install notes.\n".getBytes(StandardCharsets.UTF_8));
            addEntry(
                    jar,
                    PluginScanner.AI_CONTRACT_ENTRY,
                    "# AI contract\n\nBoundary for tests.\n".getBytes(StandardCharsets.UTF_8));
            if (includeProvider) {
                addEntry(
                        jar,
                        PluginScanner.PROVIDER_ENTRY,
                        "io.example.MissingProvider\n".getBytes(StandardCharsets.UTF_8));
            }
        }
        Files.writeString(
                directory.resolve(fileName + ".sha256"),
                sha256(artifact),
                StandardCharsets.US_ASCII);
        return artifact;
    }

    private void addEntry(JarOutputStream jar, String name, byte[] content) throws IOException {
        jar.putNextEntry(new JarEntry(name));
        jar.write(content);
        jar.closeEntry();
    }

    private String sha256(Path artifact) throws Exception {
        return HexFormat.of()
                .formatHex(
                        MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(artifact)));
    }
}
