package io.framework.core.plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * release-manifest.json 的 Ed25519 发布者签名（ADR-0085 / PLUG-02 切片）。 {@code release-manifest.sig}
 * 缺席时兼容；存在则 fail-closed 验签。
 */
public final class PluginReleaseManifestSignature {
    public static final String FILE_NAME = "release-manifest.sig";
    private static final String ALGORITHM = "Ed25519";
    private static final int MAX_SIGNATURE_FILE_BYTES = 1024;

    private PluginReleaseManifestSignature() {}

    public static Path pathIn(Path releaseRoot) {
        return Objects.requireNonNull(releaseRoot, "releaseRoot").resolve(FILE_NAME);
    }

    public static List<PublicKey> parsePublicKeys(Collection<String> base64Keys) {
        if (base64Keys == null || base64Keys.isEmpty()) return List.of();
        List<PublicKey> keys = new ArrayList<>();
        try {
            KeyFactory factory = KeyFactory.getInstance(ALGORITHM);
            for (String raw : base64Keys) {
                if (raw == null || raw.isBlank()) continue;
                byte[] encoded = Base64.getDecoder().decode(raw.trim());
                keys.add(factory.generatePublic(new X509EncodedKeySpec(encoded)));
            }
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new PluginScanException(
                    "Invalid trusted Ed25519 public key: " + ex.getMessage(), ex);
        }
        return List.copyOf(keys);
    }

    public static PrivateKey parsePrivateKey(String base64Pkcs8) {
        if (base64Pkcs8 == null || base64Pkcs8.isBlank())
            throw new IllegalArgumentException("private key is required");
        try {
            byte[] encoded = Base64.getDecoder().decode(base64Pkcs8.trim());
            return KeyFactory.getInstance(ALGORITHM)
                    .generatePrivate(new PKCS8EncodedKeySpec(encoded));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalArgumentException(
                    "Invalid Ed25519 private key: " + ex.getMessage(), ex);
        }
    }

    public static String publicKeyBase64(PublicKey publicKey) {
        return Base64.getEncoder()
                .encodeToString(Objects.requireNonNull(publicKey, "publicKey").getEncoded());
    }

    public static String privateKeyBase64(PrivateKey privateKey) {
        return Base64.getEncoder()
                .encodeToString(Objects.requireNonNull(privateKey, "privateKey").getEncoded());
    }

    public static byte[] sign(byte[] manifestBytes, PrivateKey privateKey) {
        Objects.requireNonNull(manifestBytes, "manifestBytes");
        Objects.requireNonNull(privateKey, "privateKey");
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.initSign(privateKey);
            signature.update(manifestBytes);
            return signature.sign();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Cannot sign release-manifest", ex);
        }
    }

    public static void write(Path releaseRoot, byte[] signatureBytes) throws IOException {
        Objects.requireNonNull(signatureBytes, "signatureBytes");
        Path root = Objects.requireNonNull(releaseRoot, "releaseRoot").toAbsolutePath().normalize();
        Files.createDirectories(root);
        Path target = pathIn(root);
        Path temp = root.resolve(FILE_NAME + ".tmp");
        String encoded = Base64.getEncoder().encodeToString(signatureBytes) + "\n";
        Files.writeString(temp, encoded, StandardCharsets.US_ASCII);
        try {
            Files.move(
                    temp,
                    target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static void signAndWrite(Path releaseRoot, PrivateKey privateKey) throws IOException {
        Path manifest =
                PluginReleaseManifest.pathIn(Objects.requireNonNull(releaseRoot, "releaseRoot"));
        byte[] bytes = PluginReleaseManifest.readBytes(manifest);
        write(releaseRoot, sign(bytes, privateKey));
    }

    /**
     * 若存在 {@link #FILE_NAME}，则用受信公钥验签 {@link PluginReleaseManifest#FILE_NAME}； 否则 no-op。{@code
     * requireSignature=true} 时缺少签名即失败。
     */
    public static void verifyIfPresent(
            Path releaseRoot, List<PublicKey> trustedPublicKeys, boolean requireSignature) {
        Path root = Objects.requireNonNull(releaseRoot, "releaseRoot");
        List<PublicKey> keys = trustedPublicKeys == null ? List.of() : trustedPublicKeys;
        Path sigPath = pathIn(root);
        boolean sigPresent = !Files.isSymbolicLink(sigPath) && Files.isRegularFile(sigPath);
        if (!sigPresent) {
            if (requireSignature) throw new PluginScanException(FILE_NAME + " is required");
            return;
        }
        if (keys.isEmpty())
            throw new PluginScanException(
                    FILE_NAME + " is present but no trusted Ed25519 public keys are configured");
        Path manifest = PluginReleaseManifest.pathIn(root);
        byte[] manifestBytes;
        byte[] signatureBytes;
        try {
            manifestBytes = PluginReleaseManifest.readBytes(manifest);
            if (Files.size(sigPath) > MAX_SIGNATURE_FILE_BYTES)
                throw new PluginScanException(FILE_NAME + " exceeds limit");
            String encoded;
            try (var input = Files.newInputStream(sigPath)) {
                encoded =
                        new String(
                                        input.readNBytes(MAX_SIGNATURE_FILE_BYTES + 1),
                                        StandardCharsets.US_ASCII)
                                .trim();
            }
            if (encoded.isEmpty()) throw new PluginScanException(FILE_NAME + " is empty");
            signatureBytes = Base64.getDecoder().decode(encoded);
        } catch (IOException | IllegalArgumentException ex) {
            throw new PluginScanException("Invalid " + FILE_NAME + ": " + ex.getMessage(), ex);
        }
        for (PublicKey key : keys) {
            if (verify(manifestBytes, signatureBytes, key)) return;
        }
        throw new PluginScanException(FILE_NAME + " verification failed for all trusted keys");
    }

    private static boolean verify(byte[] manifestBytes, byte[] signatureBytes, PublicKey key) {
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.initVerify(key);
            signature.update(manifestBytes);
            return signature.verify(signatureBytes);
        } catch (GeneralSecurityException ex) {
            return false;
        }
    }
}
