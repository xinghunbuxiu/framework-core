package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class WebhookHmacTest {

    @Test
    void acceptsMatchingHexAndSha256Prefix() {
        String payload = "{\"ok\":true}";
        String hex = WebhookHmac.hexOf("whsec_test", payload);
        assertDoesNotThrow(() -> WebhookHmac.verifyOrThrow("whsec_test", payload, hex));
        assertDoesNotThrow(() -> WebhookHmac.verifyOrThrow("whsec_test", payload, "sha256=" + hex));
    }

    @Test
    void rejectsMissingOrMismatchedWhenSecretConfigured() {
        String payload = "{\"ok\":true}";
        assertThrows(
                IllegalArgumentException.class,
                () -> WebhookHmac.verifyOrThrow("whsec_test", payload, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> WebhookHmac.verifyOrThrow("whsec_test", payload, "00"));
    }

    @Test
    void skipsWhenSecretAbsent() {
        assertDoesNotThrow(() -> WebhookHmac.verifyOrThrow(null, "{}", null));
        assertDoesNotThrow(() -> WebhookHmac.verifyOrThrow("  ", "{}", null));
    }
}
