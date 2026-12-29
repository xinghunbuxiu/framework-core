package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class HttpRestInvokerLimitTest {

    @Test
    void streamsAndTruncatesOversizedResponseWithoutBufferingAllCharsInResult() throws Exception {
        int oversized = HttpRestInvoker.MAX_BODY_CHARS + 8_192;
        String payload = "a".repeat(oversized);
        HttpRestInvoker.LimitedBody limited =
                HttpRestInvoker.readLimitedBody(
                        new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)));
        assertTrue(limited.truncated());
        assertEquals(HttpRestInvoker.MAX_BODY_CHARS, limited.text().length());
    }

    @Test
    void keepsSmallResponseIntact() throws Exception {
        HttpRestInvoker.LimitedBody limited =
                HttpRestInvoker.readLimitedBody(
                        new ByteArrayInputStream("{\"ok\":true}".getBytes(StandardCharsets.UTF_8)));
        assertFalse(limited.truncated());
        assertEquals("{\"ok\":true}", limited.text());
    }
}
