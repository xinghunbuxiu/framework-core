package io.framework.api.secret;

import java.util.regex.Pattern;

/** Validates opaque handles without resolving secret material or depending on the kernel. */
public final class SecretHandles {
    private static final Pattern HANDLE =
            Pattern.compile("^(secret|certificate):[A-Za-z0-9._@/\\-]{1,180}$");
    private static final Pattern PLAINTEXT =
            Pattern.compile(
                    "(?i)(sk_live|sk_test|pk_live|BEGIN (RSA )?PRIVATE KEY|-----BEGIN|wx[a-f0-9]{16}|"
                            + "xox[abprs]-|AKIA[0-9A-Z]{16}|bearer\\s+[A-Za-z0-9._~+/=-]{12,}|"
                            + "(?:secret|password|token|api[_-]?key)\\s*=)");

    private SecretHandles() {}

    public static String requireHandle(String value, String field) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(field + " is required");
        String normalized = value.trim();
        rejectPlaintextSecret(normalized, field);
        if (!HANDLE.matcher(normalized).matches())
            throw new IllegalArgumentException(
                    field + " must look like secret:<id> or certificate:<id>");
        return normalized;
    }

    public static void rejectPlaintextSecret(String value, String field) {
        if (value != null && PLAINTEXT.matcher(value).find())
            throw new IllegalArgumentException(
                    field + " must not contain plaintext secret material");
    }
}
