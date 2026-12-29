package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.node.NodeManifest;
import io.framework.api.plugin.PluginManifest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginReleaseManifestSignatureTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @TempDir Path directory;

    @Test
    void verifyIfPresentIsNoOpWhenSignatureAbsent() throws Exception {
        Path root = preparedRoot();
        assertThatCode(() -> PluginReleaseManifestSignature.verifyIfPresent(root, List.of(), false))
                .doesNotThrowAnyException();
    }

    @Test
    void requireSignatureFailsWhenAbsent() throws Exception {
        Path root = preparedRoot();
        assertThatThrownBy(
                        () -> PluginReleaseManifestSignature.verifyIfPresent(root, List.of(), true))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining(PluginReleaseManifestSignature.FILE_NAME);
    }

    @Test
    void signaturePresentWithoutTrustedKeysFailsClosed() throws Exception {
        Path root = preparedRoot();
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        PluginReleaseManifestSignature.signAndWrite(root, pair.getPrivate());
        assertThatThrownBy(
                        () ->
                                PluginReleaseManifestSignature.verifyIfPresent(
                                        root, List.of(), false))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("no trusted");
    }

    @Test
    void validSignaturePasses() throws Exception {
        Path root = preparedRoot();
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        PluginReleaseManifestSignature.signAndWrite(root, pair.getPrivate());
        assertThatCode(
                        () ->
                                PluginReleaseManifestSignature.verifyIfPresent(
                                        root, List.of(pair.getPublic()), true))
                .doesNotThrowAnyException();
    }

    @Test
    void tamperedManifestFailsVerification() throws Exception {
        Path root = preparedRoot();
        KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        PluginReleaseManifestSignature.signAndWrite(root, pair.getPrivate());
        Files.writeString(
                PluginReleaseManifest.pathIn(root),
                Files.readString(PluginReleaseManifest.pathIn(root)) + "\n",
                StandardCharsets.UTF_8);
        assertThatThrownBy(
                        () ->
                                PluginReleaseManifestSignature.verifyIfPresent(
                                        root, List.of(pair.getPublic()), false))
                .isInstanceOf(PluginScanException.class)
                .hasMessageContaining("verification failed");
    }

    private Path preparedRoot() throws Exception {
        Path root = directory.resolve("release-root");
        Files.createDirectories(root);
        writeArtifact(root, "base.jar", manifest("io.example.base", "1.0.0", "demo.base.run"));
        List<PluginArtifact> scanned =
                new PluginScanner(mapper).scan(root, "0.1.0-SNAPSHOT").plugins();
        PluginReleaseManifest.write(
                root, PluginReleaseManifest.fromArtifacts("0.1.0-SNAPSHOT", scanned), mapper);
        return root;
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
