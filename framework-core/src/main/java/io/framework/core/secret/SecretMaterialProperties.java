package io.framework.core.secret;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 托管密文 Key Ring 配置：活动密钥 + 可选历史密钥（仅解密）。
 * 主密钥仅来自部署配置，不得写入数据库或普通配置导出。
 */
@ConfigurationProperties(prefix = "framework.secret-material")
public class SecretMaterialProperties {
    /**
     * 活动密钥材料（base64 编码的 32 字节 AES-256 密钥）。
     */
    private String masterKey = "";

    /**
     * 活动密钥版本标签；新写入密文使用该版本。
     */
    private String keyVersion = "";

    /**
     * 历史版本 → base64 密钥；仅用于解密旧密文，不得用于新 seal。
     */
    private Map<String, String> previousKeys = new LinkedHashMap<>();

    public String getMasterKey() {
        return masterKey;
    }

    public void setMasterKey(String masterKey) {
        this.masterKey = masterKey == null ? "" : masterKey;
    }

    public String getKeyVersion() {
        return keyVersion;
    }

    public void setKeyVersion(String keyVersion) {
        this.keyVersion = keyVersion == null ? "" : keyVersion;
    }

    public Map<String, String> getPreviousKeys() {
        return Map.copyOf(previousKeys);
    }

    public void setPreviousKeys(Map<String, String> previousKeys) {
        this.previousKeys = previousKeys == null ? new LinkedHashMap<>() : new LinkedHashMap<>(previousKeys);
    }
}
