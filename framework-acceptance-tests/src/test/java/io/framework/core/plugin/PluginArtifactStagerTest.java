package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
            assertThat(Files.readString(staged.directory().resolve("alpha.jar.sha256")))
                    .isEqualTo(sha256(original));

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
        Files.writeString(
                directory.resolve("outside.jar.sha256"), sha256(Files.readAllBytes(outside)));
        Files.createSymbolicLink(source.resolve("alpha.jar"), outside);
        Files.copy(directory.resolve("outside.jar.sha256"), source.resolve("alpha.jar.sha256"));

        PluginArtifactStager stager = new PluginArtifactStager(directory.resolve("staging"));
        assertThatThrownBy(() -> stager.stage(source))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("non-symbolic");
    }

    @Test
    void defersStagedArtifactDeletionUntilLastRuntimeLeaseIsReleased() throws Exception {
        Path source = Files.createDirectory(directory.resolve("leased-source"));
        byte[] bytes = "leased plugin bytes".getBytes(StandardCharsets.UTF_8);
        Path artifact = source.resolve("alpha.jar");
        Files.write(artifact, bytes);
        Files.writeString(source.resolve("alpha.jar.sha256"), sha256(bytes));

        var staged = new PluginArtifactStager(directory.resolve("leased-staging")).stage(source);
        Path stagedArtifact = staged.directory().resolve("alpha.jar");
        var lease = staged.retain();

        staged.close();

        assertThat(stagedArtifact).exists();
        assertThat(Files.readAllBytes(stagedArtifact)).containsExactly(bytes);
        assertThatThrownBy(staged::retain)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("closing");

        lease.close();
        assertThat(stagedArtifact).doesNotExist();
        lease.close();
    }

    @Test
    void multipleRuntimeLeasesKeepArtifactsUntilEveryLeaseIsReleased() throws Exception {
        Path source = Files.createDirectory(directory.resolve("multi-lease-source"));
        byte[] bytes = "shared leased plugin bytes".getBytes(StandardCharsets.UTF_8);
        Path artifact = source.resolve("alpha.jar");
        Files.write(artifact, bytes);
        Files.writeString(source.resolve("alpha.jar.sha256"), sha256(bytes));

        var staged =
                new PluginArtifactStager(directory.resolve("multi-lease-staging")).stage(source);
        Path stagedArtifact = staged.directory().resolve("alpha.jar");
        var first = staged.retain();
        var second = staged.retain();

        staged.close();
        first.close();
        assertThat(stagedArtifact).exists();

        second.close();
        assertThat(stagedArtifact).doesNotExist();
    }

    private String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
