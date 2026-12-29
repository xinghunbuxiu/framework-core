package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.server.ResponseStatusException;

class PluginPackagedDocsServiceTest {
    @TempDir Path directory;

    @Test
    void listsAndReadsPackagedDocsFromStoredArtifact() throws Exception {
        String sha = writeStoredPluginJar();
        PluginInstallationService installations = mock(PluginInstallationService.class);
        when(installations.findRequired("io.framework.demo"))
                .thenReturn(
                        new PluginInstallationService.Installation(
                                "io.framework.demo",
                                "0.1.0-SNAPSHOT",
                                sha,
                                sha + ".jar",
                                "ACTIVE",
                                null,
                                1L,
                                null,
                                null));

        PluginArtifactPipeline pipeline =
                new PluginArtifactPipeline(
                        directory.resolve("staging"),
                        directory.resolve("artifacts"),
                        new ObjectMapper());
        @SuppressWarnings("unchecked")
        ObjectProvider<PluginArtifactPipeline> pipelines = mock(ObjectProvider.class);
        when(pipelines.getIfAvailable()).thenReturn(pipeline);

        PluginPackagedDocsService docs = new PluginPackagedDocsService(installations, pipelines);
        PluginPackagedDocsService.DocsIndex index = docs.list("io.framework.demo");
        assertThat(index.docs()).containsExactly("README.md", "AI_CONTRACT.md");
        assertThat(index.artifactSha256()).isEqualTo(sha);

        PluginPackagedDocsService.DocContent readme = docs.get("io.framework.demo", "README.md");
        assertThat(readme.content()).contains("Demo plugin");
        assertThat(readme.docName()).isEqualTo("README.md");
    }

    @Test
    void rejectsUnknownDocName() throws Exception {
        String sha = writeStoredPluginJar();
        PluginInstallationService installations = mock(PluginInstallationService.class);
        when(installations.findRequired("io.framework.demo"))
                .thenReturn(
                        new PluginInstallationService.Installation(
                                "io.framework.demo",
                                "0.1.0-SNAPSHOT",
                                sha,
                                sha + ".jar",
                                "ACTIVE",
                                null,
                                1L,
                                null,
                                null));
        PluginArtifactPipeline pipeline =
                new PluginArtifactPipeline(
                        directory.resolve("staging"),
                        directory.resolve("artifacts"),
                        new ObjectMapper());
        @SuppressWarnings("unchecked")
        ObjectProvider<PluginArtifactPipeline> pipelines = mock(ObjectProvider.class);
        when(pipelines.getIfAvailable()).thenReturn(pipeline);
        PluginPackagedDocsService docs = new PluginPackagedDocsService(installations, pipelines);

        assertThatThrownBy(() -> docs.get("io.framework.demo", "SECRET.md"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("docName");
    }

    private String writeStoredPluginJar() throws Exception {
        Path source = directory.resolve("source");
        Files.createDirectories(source);
        Path jar = source.resolve("demo.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            put(out, PluginScanner.README_ENTRY, "# Demo plugin\n\nHuman notes.\n");
            put(out, PluginScanner.AI_CONTRACT_ENTRY, "# AI contract\n\nBoundary.\n");
        }
        String sha =
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(Files.readAllBytes(jar)));
        Path artifacts = directory.resolve("artifacts");
        Files.createDirectories(artifacts);
        Files.copy(jar, artifacts.resolve(sha + ".jar"));
        return sha;
    }

    private static void put(JarOutputStream out, String name, String text) throws Exception {
        out.putNextEntry(new JarEntry(name));
        out.write(text.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }
}
