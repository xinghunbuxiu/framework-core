package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginProviderLoaderTest {
    private static final String PLUGIN_ID = "io.test.plugin";
    private static final String PROVIDER_CLASS = "io.test.plugin.TestProvider";
    private static final String ACTION = "test.run";
    private static final String CONTRIBUTION = "resource";

    @TempDir Path directory;

    @Test
    void loadsProviderInDedicatedClassLoaderAndVerifiesDeclaredActions() throws Exception {
        Path artifactPath = buildPluginJar();
        PluginArtifact artifact = artifact(artifactPath, List.of(ACTION));
        PluginContext context = context();

        try (LoadedPlugin loaded = new PluginProviderLoader().load(artifact, context)) {
            assertThat(loaded.provider().pluginId()).isEqualTo(PLUGIN_ID);
            assertThat(loaded.provider().getClass().getName()).isEqualTo(PROVIDER_CLASS);
            assertThat(loaded.provider().getClass().getClassLoader())
                    .isNotSameAs(FrameworkPluginProvider.class.getClassLoader());
            assertThat(loaded.contributions()).containsOnlyKeys(CONTRIBUTION);
            assertThat(loaded.contributions().get(CONTRIBUTION).handlers())
                    .containsOnlyKeys(ACTION);
        }
    }

    @Test
    void rejectsProviderContributionThatDiffersFromManifest() throws Exception {
        Path artifactPath = buildPluginJar();
        PluginArtifact artifact = artifact(artifactPath, List.of("different.action"));

        assertThatThrownBy(() -> new PluginProviderLoader().load(artifact, context()))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageContaining("Provider handlers do not match declared actions");
    }

    @Test
    void rejectsArtifactModifiedAfterScanning() throws Exception {
        Path artifactPath = buildPluginJar();
        PluginArtifact scanned = artifact(artifactPath, List.of(ACTION));
        Files.writeString(artifactPath, "modified after scan", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> new PluginProviderLoader().load(scanned, context()))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageContaining("changed after scanning");
    }

    @Test
    void rejectsProviderClassNameThatDiffersFromScannedMetadata() throws Exception {
        Path artifactPath = buildPluginJar();
        PluginArtifact artifact =
                new PluginArtifact(
                        artifactPath,
                        sha256(artifactPath),
                        manifest(List.of(ACTION)),
                        "io.test.plugin.OtherProvider");

        assertThatThrownBy(() -> new PluginProviderLoader().load(artifact, context()))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageContaining("Loaded provider does not match scanned provider metadata");
    }

    private PluginContext context() {
        return new PluginContext() {
            @Override
            public <T> T service(String serviceId, Class<T> serviceContract) {
                return null;
            }

            @Override
            public Map<String, String> configuration() {
                return Map.of();
            }
        };
    }

    private PluginArtifact artifact(Path path, List<String> actions) {
        return new PluginArtifact(path, sha256(path), manifest(actions), PROVIDER_CLASS);
    }

    private String sha256(Path path) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot hash test artifact", e);
        }
    }

    private PluginManifest manifest(List<String> actions) {
        var schema = JsonNodeFactory.instance.objectNode().put("type", "object");
        var entries =
                actions.stream()
                        .map(
                                action ->
                                        new NodeManifest.Entry(
                                                action,
                                                NodeManifest.Exposure.EXTERNAL,
                                                NodeManifest.Requirement.NOT_REQUIRED,
                                                NodeManifest.Requirement.NOT_REQUIRED,
                                                NodeManifest.Requirement.NOT_REQUIRED,
                                                schema,
                                                schema))
                        .toList();
        var contribution =
                new PluginManifest.NodeContributionDescriptor(
                        CONTRIBUTION, "APP.test/RESOURCE", entries);
        return new PluginManifest(
                2,
                PLUGIN_ID,
                "1.0.0",
                new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
                List.of(),
                List.of(),
                List.of(contribution));
    }

    private Path buildPluginJar() throws Exception {
        Path sourceRoot = directory.resolve("source");
        Path classes = directory.resolve("classes");
        Path source = sourceRoot.resolve("io/test/plugin/TestProvider.java");
        Files.createDirectories(source.getParent());
        Files.createDirectories(classes);
        Files.writeString(source, providerSource(), StandardCharsets.UTF_8);

        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("Tests require a JDK compiler");
        String classpath =
                System.getProperty("java.class.path")
                        + System.getProperty("path.separator")
                        + System.getProperty("surefire.test.class.path", "");
        int result =
                compiler.run(
                        null,
                        null,
                        null,
                        "-proc:none",
                        "-classpath",
                        classpath,
                        "-d",
                        classes.toString(),
                        source.toString());
        if (result != 0) throw new IllegalStateException("Cannot compile plugin test provider");

        Path jarPath = directory.resolve("test-plugin.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(jarPath))) {
            Path providerClass = classes.resolve("io/test/plugin/TestProvider.class");
            addEntry(jar, "io/test/plugin/TestProvider.class", Files.readAllBytes(providerClass));
            addEntry(
                    jar,
                    PluginScanner.PROVIDER_ENTRY,
                    (PROVIDER_CLASS + "\n").getBytes(StandardCharsets.UTF_8));
        }
        return jarPath;
    }

    private String providerSource() {
        return """
            package io.test.plugin;
            import io.framework.api.plugin.FrameworkPluginProvider;
            import io.framework.api.plugin.PluginContext;
            import io.framework.api.plugin.NodeContribution;
            import java.util.Collection;
            import java.util.List;
            import java.util.Map;
            public final class TestProvider implements FrameworkPluginProvider {
                public String pluginId() { return "io.test.plugin"; }
                public Collection<NodeContribution> contribute(PluginContext context) {
                    return List.of(new NodeContribution("resource", Map.of(
                        "test.run", (input, authenticated) -> input
                    )));
                }
            }
            """;
    }

    private void addEntry(JarOutputStream jar, String name, byte[] content) throws IOException {
        jar.putNextEntry(new JarEntry(name));
        jar.write(content);
        jar.closeEntry();
    }
}
