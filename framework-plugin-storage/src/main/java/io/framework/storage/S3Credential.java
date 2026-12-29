package io.framework.storage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.storage.StorageObjectAccess;

/** Secret 明文 JSON：{@code {"accessKey":"...","secretKey":"..."}}。 */
final class S3Credential {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private S3Credential() {}

    static StorageObjectAccess.S3Credentials parse(String plaintext) {
        if (plaintext == null || plaintext.isBlank())
            throw new IllegalArgumentException("S3 credential plaintext is required");
        try {
            JsonNode root = MAPPER.readTree(plaintext);
            String accessKey = text(root, "accessKey");
            String secretKey = text(root, "secretKey");
            if (accessKey == null || secretKey == null)
                throw new IllegalArgumentException(
                        "S3 credential requires accessKey and secretKey");
            return new StorageObjectAccess.S3Credentials(accessKey, secretKey);
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("S3 credential JSON is invalid", exception);
        }
    }

    private static String text(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) return null;
        String value = node.asText();
        return value == null || value.isBlank() ? null : value.trim();
    }
}
