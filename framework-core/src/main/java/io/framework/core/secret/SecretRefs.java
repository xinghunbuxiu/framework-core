package io.framework.core.secret;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;

/**
 * 不透明的 secret / certificate 句柄。形似明文密钥的值会被拒绝。
 */
public final class SecretRefs {
    private static final Pattern HANDLE =
        Pattern.compile("^(secret|certificate):[A-Za-z0-9._@/\\-]{1,180}$");
    private static final Pattern LOOKS_LIKE_SECRET =
        Pattern.compile("(?i)(sk_live|sk_test|pk_live|BEGIN (RSA )?PRIVATE KEY|-----BEGIN|"
            + "wx[a-f0-9]{16}|xox[abprs]-|AKIA[0-9A-Z]{16}|bearer\\s+[A-Za-z0-9._~+/=-]{12,}|"
            + "(?:secret|password|token|api[_-]?key)\\s*=)");

    private SecretRefs() {}

    public static String requireHandle(String value, String fieldName) {
        if (value == null || value.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, fieldName + " is required");
        String handle = value.trim();
        rejectPlaintextSecret(handle, fieldName);
        if (!HANDLE.matcher(handle).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                fieldName + " must look like secret:<id> or certificate:<id>");
        return handle;
    }

    public static void rejectPlaintextSecret(String value, String fieldName) {
        if (value == null || value.isBlank()) return;
        if (LOOKS_LIKE_SECRET.matcher(value.trim()).find())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                fieldName + " must not contain plaintext secret material");
    }

    public static String refKind(String handle) {
        String normalized = requireHandle(handle, "secretRef");
        return normalized.startsWith("certificate:") ? SecretCodes.KIND_CERTIFICATE : SecretCodes.KIND_SECRET;
    }
}
