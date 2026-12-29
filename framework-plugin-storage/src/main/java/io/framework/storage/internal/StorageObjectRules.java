package io.framework.storage.internal;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

import static io.framework.api.storage.StorageObjectAccess.TYPE_LOCAL;
import static io.framework.api.storage.StorageObjectAccess.TYPE_S3;

/** Storage provider 与 object 元数据的输入边界规则。 */
final class StorageObjectRules {
    private static final Pattern ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final ObjectMapper CONFIG_MAPPER = new ObjectMapper();

    private StorageObjectRules() {}

    static void validateCredentialBinding(String providerType, String secret, String connection) {
        if (TYPE_LOCAL.equals(providerType)) {
            if (secret != null)
                throw badRequest("LOCAL provider must not set credentialSecretRef");
            if (connection != null)
                throw badRequest("LOCAL provider must not set connectionId");
            return;
        }
        if (!TYPE_S3.equals(providerType))
            return;
        if (secret != null && connection != null)
            throw badRequest("S3 provider must not set both connectionId and credentialSecretRef");
        if (secret == null && connection == null)
            throw badRequest("S3 provider requires connectionId or credentialSecretRef");
    }

    static String configText(String configJson, String field) {
        if (configJson == null || configJson.isBlank())
            return null;
        try {
            JsonNode node = CONFIG_MAPPER.readTree(configJson).get(field);
            if (node == null || node.isNull())
                return null;
            String value = node.asText();
            return value == null || value.isBlank() ? null : value.trim();
        } catch (JsonProcessingException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "connection configJson is invalid", exception);
        }
    }

    static String firstNonBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank())
            return primary.trim();
        if (fallback != null && !fallback.isBlank())
            return fallback.trim();
        return null;
    }

    static int normalizeExpire(int expireSeconds) {
        if (expireSeconds <= 0)
            return StorageCodes.DEFAULT_PRESIGN_SECONDS;
        if (expireSeconds > StorageCodes.MAX_PRESIGN_SECONDS)
            throw badRequest("expireSeconds too large");
        return expireSeconds;
    }

    static String requireProviderType(String providerType) {
        if (providerType == null || providerType.isBlank())
            throw badRequest("providerType is required");
        String type = providerType.trim().toUpperCase(Locale.ROOT);
        if (!TYPE_LOCAL.equals(type) && !TYPE_S3.equals(type))
            throw badRequest("providerType is invalid");
        return type;
    }

    static String requireId(String value, String field) {
        if (value == null || value.isBlank())
            throw badRequest(field + " is required");
        String id = value.trim();
        if (!ID.matcher(id).matches())
            throw badRequest(field + " is invalid");
        return id;
    }

    static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank())
            throw badRequest("displayName is required");
        String name = displayName.trim();
        if (name.length() > 200)
            throw badRequest("displayName is too long");
        return name;
    }

    static String requireContentType(String contentType) {
        if (contentType == null || contentType.isBlank())
            throw badRequest("contentType is required");
        String type = contentType.trim().toLowerCase(Locale.ROOT);
        if (type.length() > 200)
            throw badRequest("contentType is too long");
        return type;
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定须显式 owner。 */
    static String requireOwnerAppCode(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException | AppScope.AppScopeMismatchException exception) {
            throw badRequest(exception.getMessage());
        }
    }

    static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound())
            return requireOwnerAppCode(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank())
            return null;
        return ownerAppCode.trim();
    }

    static String optionalText(String value, int max, String field) {
        if (value == null || value.isBlank())
            return null;
        String text = value.trim();
        if (text.length() > max)
            throw badRequest(field + " is too long");
        return text;
    }

    static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
