package io.framework.core.secret;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** 托管密钥材料的 AES-256-GCM。仅持久化密文，永不落盘明文。 加密使用 Key Ring 活动密钥；解密必须按记录 keyVersion 选择密钥。 */
@Component
public class SecretMaterialCrypto {
    private static final int GCM_TAG_BITS = 128;
    private static final int NONCE_BYTES = 12;

    private final SecretMaterialKeyRing keyRing;
    private final SecureRandom random = new SecureRandom();

    public SecretMaterialCrypto(SecretMaterialKeyRing keyRing) {
        this.keyRing = Objects.requireNonNull(keyRing, "keyRing");
    }

    public String keyVersion() {
        return keyRing.activeVersion();
    }

    public SecretMaterialKeyRing keyRing() {
        return keyRing;
    }

    public record Sealed(
            String cipherB64,
            String nonceB64,
            String contentSha256,
            int byteLength,
            String keyVersion) {}

    public Sealed seal(String plaintext) {
        if (plaintext == null || plaintext.isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Secret material cannot be empty");
        byte[] plain = plaintext.getBytes(StandardCharsets.UTF_8);
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        String version = keyRing.activeVersion();
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(
                    Cipher.ENCRYPT_MODE, key(version), new GCMParameterSpec(GCM_TAG_BITS, nonce));
            byte[] sealed = cipher.doFinal(plain);
            return new Sealed(
                    Base64.getEncoder().encodeToString(sealed),
                    Base64.getEncoder().encodeToString(nonce),
                    sha256Hex(plain),
                    plain.length,
                    version);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR, "Secret material encryption failed");
        }
    }

    /** 按存储的 keyVersion 选择密钥解密。未知版本或错误密钥/密文均 fail-closed。 */
    public String open(String cipherB64, String nonceB64, String keyVersion) {
        try {
            byte[] cipherBytes = Base64.getDecoder().decode(cipherB64);
            byte[] nonce = Base64.getDecoder().decode(nonceB64);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(
                    Cipher.DECRYPT_MODE,
                    key(keyVersion),
                    new GCMParameterSpec(GCM_TAG_BITS, nonce));
            return new String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8);
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR, "Secret material decryption failed");
        }
    }

    private SecretKey key(String keyVersion) {
        return new SecretKeySpec(keyRing.requireKey(keyVersion), "AES");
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
