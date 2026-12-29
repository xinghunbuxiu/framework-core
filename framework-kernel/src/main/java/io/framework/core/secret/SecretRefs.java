package io.framework.core.secret;

import io.framework.api.secret.SecretHandles;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 不透明的 secret / certificate 句柄。形似明文密钥的值会被拒绝。 */
public final class SecretRefs {
    private SecretRefs() {}

    public static String requireHandle(String value, String fieldName) {
        try {
            return SecretHandles.requireHandle(value, fieldName);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, invalid.getMessage(), invalid);
        }
    }

    public static void rejectPlaintextSecret(String value, String fieldName) {
        try {
            SecretHandles.rejectPlaintextSecret(value, fieldName);
        } catch (IllegalArgumentException invalid) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, invalid.getMessage(), invalid);
        }
    }

    public static String refKind(String handle) {
        String normalized = requireHandle(handle, "secretRef");
        return normalized.startsWith("certificate:")
                ? SecretCodes.KIND_CERTIFICATE
                : SecretCodes.KIND_SECRET;
    }
}
