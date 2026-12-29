package io.framework.core.support;

import io.framework.api.security.DiagnosticRedaction;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticRedactionTest {
    @Test
    void redactsBearerUriAndPromptFields() {
        String scrubbed = DiagnosticRedaction.redact(
            "failed https://x.example/a Bearer tok {\"prompt\":\"secret words\"}");
        assertFalse(scrubbed.contains("tok"));
        assertFalse(scrubbed.contains("https://"));
        assertFalse(scrubbed.contains("secret words"));
        assertTrue(scrubbed.contains("Bearer ***"));
        assertTrue(scrubbed.contains("***"));
    }
}
