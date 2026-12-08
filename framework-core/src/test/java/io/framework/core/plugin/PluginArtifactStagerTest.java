package io.framework.core.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PluginArtifactStagerTest {
    @TempDir Path directory;

    @Test
    void stagesVerifiedCopyAndDoesNotDependOnMutableSourceAfterward() throws Exception {
        Path source = Files.createDirectory(directory.resolve("source"));
        Path artifact = source.resolve("alpha.jar");
        byte[] original = "verified plugin bytes".getBytes(StandardCharsets.UTF_8);
        Files.write(artifact, original);
        Files.writeString(source.resolve("alpha.jar.sha256"), sha256(original));

        PluginArtifactStager stager = new PluginArtifactStager(directory.resolve("staging"));
        try (var staged = stager.stage(source)) {
            Path stagedArtifact = staged.directory().resolve("alpha.jar");
            assertThat(Files.readAllBytes(stagedArtifact)).containsExactly(original);
            assertThat(Files.readString(staged.directory().resolve("alpha.jar.sha256"))).isEqualTo(sha256(original));

            Files.writeString(artifact, "mutated source");
            assertThat(Files.readAllBytes(stagedArtifact)).containsExactly(original);
        }
        assertThat(Files.exists(directory.resolve("staging"))).isTrue();
        try (var children = Files.list(directory.resolve("staging"))) {
            assertThat(children).isEmpty();
        }
    }

    @Test
    void rejectsChecksumMismatchBeforeReturningStagedSet() throws Exception {
        Path source = Files.createDirectory(directory.resolve("source"));
        Files.writeString(source.resolve("alpha.jar"), "plugin bytes");
        Files.writeString(source.resolve("alpha.jar.sha256"), "0".repeat(64));

        PluginArtifactStager stager = new PluginArtifactStager(directory.resolve("staging"));
        assertThatThrownBy(() -> stager.stage(source))
            .isInstanceOf(PluginScanException.class)
            .hasMessageContaining("checksum does not match");
        try (var children = Files.list(directory.resolve("staging"))) {
            assertThat(children).isEmpty();
        }
    }

    @Test
    void rejectsSymbolicLinkArtifacts() throws Exception {
        Path source = Files.createDirectory(directory.resolve("source"));
        Path outside = directory.resolve("outside.jar");
        Files.writeString(outside, "plugin bytes");
        Files.writeString(directory.resolve("outside.jar.sha256"), sha256(Files.readAllBytes(outside)));
        Files.createSymbolicLink(source.resolve("alpha.jar"), outside);
        Files.copy(directory.resolve("outside.jar.sha256"), source.resolve("alpha.jar.sha256"));

        PluginArtifactStager stager = new PluginArtifactStager(directory.resolve("staging"));
        assertThatThrownBy(() -> stager.stage(source))
            .isInstanceOf(PluginScanException.class)
            .hasMessageContaining("non-symbolic");
    }

    private String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
