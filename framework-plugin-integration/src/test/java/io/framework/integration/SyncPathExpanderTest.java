package io.framework.integration;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyncPathExpanderTest {

    @Test
    void expandsTopLevelPlaceholders() {
        assertEquals("/v1/orders/42",
            SyncPathExpander.expand("/v1/orders/{orderId}", "{\"orderId\":\"42\"}"));
    }

    @Test
    void failsClosedWhenPlaceholderMissing() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> SyncPathExpander.expand("/v1/orders/{orderId}", "{}"));
        assertTrue(error.getMessage().contains("orderId"));
    }
}
