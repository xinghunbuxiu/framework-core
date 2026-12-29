package io.framework.integration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Inbound webhook HMAC-SHA256 校验（ADR-0108）。不回显密钥。 */
final class WebhookHmac {
    private WebhookHmac() {}

    static void verifyOrThrow(String webhookHmacSecret, String payloadJson, String signature) {
        if (webhookHmacSecret == null || webhookHmacSecret.isBlank()) return;
        if (signature == null || signature.isBlank())
            throw new IllegalArgumentException(
                    "signature is required when webhookHmacSecret is configured");
        byte[] expected = hmacSha256(webhookHmacSecret, payloadJson == null ? "{}" : payloadJson);
        byte[] provided = decodeSignature(signature.trim());
        if (provided.length != expected.length || !MessageDigest.isEqual(expected, provided))
            throw new IllegalArgumentException("webhook signature mismatch");
    }

    static String hexOf(String webhookHmacSecret, String payloadJson) {
        return HexFormat.of()
                .formatHex(hmacSha256(webhookHmacSecret, payloadJson == null ? "{}" : payloadJson));
    }

    private static byte[] hmacSha256(String secret, String payloadJson) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(payloadJson.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", exception);
        }
    }

    private static byte[] decodeSignature(String signature) {
        String value = signature;
        if (value.regionMatches(true, 0, "sha256=", 0, 7)) value = value.substring(7).trim();
        try {
            return HexFormat.of().parseHex(value.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("signature must be hex or sha256=<hex>", exception);
        }
    }
}
