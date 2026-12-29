package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.junit.jupiter.api.Test;

class HttpRestCredentialTest {

    @Test
    void parsesAbsoluteBaseUrlAndResolvesRelativePath() {
        HttpRestCredential credential =
                HttpRestCredential.parse(
                        "{\"baseUrl\":\"https://api.example.test/v1\",\"authorizationHeader\":\"Bearer t\"}");
        assertEquals("Bearer t", credential.authorizationHeader());
        assertEquals(
                "https://api.example.test/v1/orders?q=1",
                credential.resolve("/orders", Map.of("q", "1")).toString());
    }

    @Test
    void rejectsPathTraversalAndAbsolutePath() {
        HttpRestCredential credential =
                HttpRestCredential.parse("{\"baseUrl\":\"https://api.example.test\"}");
        assertThrows(IllegalArgumentException.class, () -> credential.resolve("/../secret", null));
        assertThrows(
                IllegalArgumentException.class,
                () -> credential.resolve("https://evil.test/", null));
    }

    @Test
    void rejectsNonHttpSchemesAndUserInfo() {
        assertThrows(
                IllegalArgumentException.class,
                () -> HttpRestCredential.parse("{\"baseUrl\":\"ftp://files.test\"}"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        HttpRestCredential.parse(
                                "{\"baseUrl\":\"https://user:pass@api.example.test\"}"));
    }

    @Test
    void parsesOptionalWebhookHmacSecret() {
        HttpRestCredential credential =
                HttpRestCredential.parse(
                        "{\"baseUrl\":\"https://api.example.test\",\"webhookHmacSecret\":\"whsec_x\"}");
        assertEquals("whsec_x", credential.webhookHmacSecret());
        assertEquals(
                null,
                HttpRestCredential.parse("{\"baseUrl\":\"https://api.example.test\"}")
                        .webhookHmacSecret());
    }
}
