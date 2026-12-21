package io.framework.core.secret;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 托管密钥材料的 AES-256-GCM。仅持久化密文，永不落盘明文。
 * 主密钥必填；不提供本地开发替代密钥。
 */
@Component
public class SecretMaterialCrypto {
    private static final int GCM_TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;

    private final byte[] masterKey;
    private final String keyVersion;
    private final SecureRandom random = new SecureRandom();

    public SecretMaterialCrypto(
        @Value("${framework.secret-material.master-key}") String masterKeyB64,
        @Value("${framework.secret-material.key-version}") String keyVersion) {
        if (masterKeyB64 == null || masterKeyB64.isBlank())
            throw new IllegalStateException("framework.secret-material.master-key is required");
        if (keyVersion == null || keyVersion.isBlank())
            throw new IllegalStateException("framework.secret-material.key-version is required");
        this.keyVersion = keyVersion.trim();
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(masterKeyB64.trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                "framework.secret-material.master-key must be base64-encoded 32 bytes", exception);
        }
        if (decoded.length != 32)
            throw new IllegalStateException(
                "framework.secret-material.master-key must decode to exactly 32 bytes");
        this.masterKey = decoded;
    }

    public String keyVersion() {
        return keyVersion;
    }

    public record Sealed(String cipherB64, String nonceB64, String contentSha256,
                         int byteLength, String keyVersion) {}

    public Sealed seal(String plaintext) {
        if (plaintext == null || plaintext.isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Secret material cannot be empty");
        byte[] plain = plaintext.getBytes(StandardCharsets.UTF_8);
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            byte[] sealed = cipher.doFinal(plain);
            return new Sealed(
                Base64.getEncoder().encodeToString(sealed),
                Base64.getEncoder().encodeToString(nonce),
                sha256Hex(plain),
                plain.length,
                keyVersion);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "Secret material encryption failed");
        }
    }

    public String open(String cipherB64, String nonceB64) {
        try {
            byte[] cipherBytes = Base64.getDecoder().decode(cipherB64);
            byte[] nonce = Base64.getDecoder().decode(nonceB64);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            return new String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8);
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                "Secret material decryption failed");
        }
    }

    private SecretKey key() {
        return new SecretKeySpec(masterKey, "AES");
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static String sha256Hex(byte[] input) {
        return HexFormat.of().formatHex(sha256(input));
    }
}
