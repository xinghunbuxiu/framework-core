package io.framework.core.secret;

import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 受控 Key Ring：活动密钥用于新加密；历史密钥仅用于按 keyVersion 解密。 未知版本或缺失密钥一律 fail-closed。 */
public final class SecretMaterialKeyRing {
    private final String activeVersion;
    private final Map<String, byte[]> keysByVersion;

    private SecretMaterialKeyRing(String activeVersion, Map<String, byte[]> keysByVersion) {
        this.activeVersion = activeVersion;
        this.keysByVersion = Map.copyOf(keysByVersion);
    }

    public static SecretMaterialKeyRing from(SecretMaterialProperties properties) {
        Objects.requireNonNull(properties, "properties");
        String activeVersion =
                requireVersionLabel(
                        properties.getKeyVersion(), "framework.secret-material.key-version");
        byte[] activeKey =
                decodeKey(properties.getMasterKey(), "framework.secret-material.master-key");
        Map<String, byte[]> keys = new LinkedHashMap<>();
        keys.put(activeVersion, activeKey);
        Map<String, String> previous = properties.getPreviousKeys();
        if (previous != null) {
            for (Map.Entry<String, String> entry : previous.entrySet()) {
                String version =
                        requireVersionLabel(
                                entry.getKey(), "framework.secret-material.previous-keys key");
                if (activeVersion.equals(version))
                    throw new IllegalStateException(
                            "framework.secret-material.previous-keys must not repeat the active key-version");
                if (keys.containsKey(version))
                    throw new IllegalStateException(
                            "Duplicate secret-material key version: " + version);
                keys.put(
                        version,
                        decodeKey(
                                entry.getValue(),
                                "framework.secret-material.previous-keys." + version));
            }
        }
        return new SecretMaterialKeyRing(activeVersion, keys);
    }

    /** 测试与程序化构造入口。 */
    public static SecretMaterialKeyRing of(
            String activeVersion, byte[] activeKey, Map<String, byte[]> previousKeys) {
        String version = requireVersionLabel(activeVersion, "activeVersion");
        if (activeKey == null || activeKey.length != 32)
            throw new IllegalArgumentException("activeKey must be exactly 32 bytes");
        Map<String, byte[]> keys = new LinkedHashMap<>();
        keys.put(version, activeKey.clone());
        if (previousKeys != null) {
            for (Map.Entry<String, byte[]> entry : previousKeys.entrySet()) {
                String previousVersion = requireVersionLabel(entry.getKey(), "previousKeys key");
                if (version.equals(previousVersion))
                    throw new IllegalArgumentException(
                            "previousKeys must not repeat activeVersion");
                byte[] key = entry.getValue();
                if (key == null || key.length != 32)
                    throw new IllegalArgumentException(
                            "previous key for " + previousVersion + " must be exactly 32 bytes");
                keys.put(previousVersion, key.clone());
            }
        }
        return new SecretMaterialKeyRing(version, keys);
    }

    public String activeVersion() {
        return activeVersion;
    }

    public Set<String> knownVersions() {
        return Collections.unmodifiableSet(keysByVersion.keySet());
    }

    public boolean hasVersion(String keyVersion) {
        return keyVersion != null && keysByVersion.containsKey(keyVersion.trim());
    }

    public byte[] requireKey(String keyVersion) {
        if (keyVersion == null || keyVersion.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR, "Secret material keyVersion is required");
        String version = keyVersion.trim();
        byte[] key = keysByVersion.get(version);
        if (key == null)
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Unknown secret material keyVersion: " + version);
        return key.clone();
    }

    private static String requireVersionLabel(String value, String name) {
        if (value == null || value.isBlank())
            throw new IllegalStateException(name + " is required");
        String version = value.trim();
        if (version.length() > 32 || !version.matches("^[A-Za-z0-9][A-Za-z0-9._-]{0,31}$"))
            throw new IllegalStateException(name + " format is invalid");
        return version;
    }

    private static byte[] decodeKey(String masterKeyB64, String name) {
        if (masterKeyB64 == null || masterKeyB64.isBlank())
            throw new IllegalStateException(name + " is required");
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(masterKeyB64.trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(name + " must be base64-encoded 32 bytes", exception);
        }
        if (decoded.length != 32)
            throw new IllegalStateException(name + " must decode to exactly 32 bytes");
        return decoded;
    }
}
