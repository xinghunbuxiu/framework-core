package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginArtifactStoreTest {
    @TempDir Path directory;

    @Test
    void storesVerifiedBytesUnderTheirContentAddressAndReusesThem() throws Exception {
        Path source = directory.resolve("upload.jar");
        byte[] bytes =
                "immutable plugin artifact".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(source, bytes);
        String digest = sha256(bytes);
        PluginArtifactStore store = new PluginArtifactStore(directory.resolve("store"));

        var first = store.put(source, digest);
        var second = store.put(source, digest);

        assertThat(first.key()).isEqualTo(digest + ".jar");
        assertThat(second.path()).isEqualTo(first.path());
        assertThat(Files.readAllBytes(first.path())).containsExactly(bytes);
        assertThat(store.verify(first.key()).sha256()).isEqualTo(digest);
        assertThat(Files.exists(directory.resolve("store").resolve(digest + ".lock"))).isTrue();
    }

    @Test
    void rejectsSourceBytesThatDoNotMatchTheExpectedDigest() throws Exception {
        Path source = directory.resolve("tampered.jar");
        Files.writeString(source, "actual bytes");
        PluginArtifactStore store = new PluginArtifactStore(directory.resolve("store"));

        assertThatThrownBy(() -> store.put(source, "0".repeat(64)))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageContaining("does not match");
        assertThat(directory.resolve("store").resolve("0".repeat(64) + ".jar")).doesNotExist();
    }

    @Test
    void neverOverwritesAnExistingContentAddressedArtifact() throws Exception {
        Path source = directory.resolve("original.jar");
        byte[] bytes = "original artifact".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(source, bytes);
        String digest = sha256(bytes);
        PluginArtifactStore store = new PluginArtifactStore(directory.resolve("store"));
        var stored = store.put(source, digest);

        stored.path().toFile().setWritable(true, true);
        Files.writeString(stored.path(), "corrupted");
        Path replacement = directory.resolve("replacement.jar");
        Files.writeString(replacement, "different bytes");

        assertThatThrownBy(() -> store.put(replacement, digest))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageContaining("does not match");
        assertThat(Files.readString(stored.path())).isEqualTo("corrupted");
    }

    @Test
    void rejectsSymbolicLinkSourcesAndMalformedKeys() throws Exception {
        Path source = directory.resolve("source.jar");
        Files.writeString(source, "plugin");
        Path link = directory.resolve("link.jar");
        Files.createSymbolicLink(link, source);
        PluginArtifactStore store = new PluginArtifactStore(directory.resolve("store"));

        assertThatThrownBy(() -> store.put(link, sha256(Files.readAllBytes(source))))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageContaining("non-symbolic");
        assertThatThrownBy(() -> store.verify("../plugin.jar"))
                .isInstanceOf(PluginLoadException.class)
                .hasMessageContaining("artifact key");
    }

    private String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
