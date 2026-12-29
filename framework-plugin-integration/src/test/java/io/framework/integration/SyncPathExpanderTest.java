package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SyncPathExpanderTest {

    @Test
    void expandsTopLevelPlaceholders() {
        assertEquals(
                "/v1/orders/42",
                SyncPathExpander.expand("/v1/orders/{orderId}", "{\"orderId\":\"42\"}"));
    }

    @Test
    void failsClosedWhenPlaceholderMissing() {
        IllegalArgumentException error =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> SyncPathExpander.expand("/v1/orders/{orderId}", "{}"));
        assertTrue(error.getMessage().contains("orderId"));
    }

    @Test
    void expandsQueryPlaceholdersAndLiterals() {
        Map<String, String> query =
                SyncPathExpander.expandQuery(
                        "{\"page\":\"{page}\",\"size\":\"20\"}", "{\"page\":\"3\"}");
        assertEquals("3", query.get("page"));
        assertEquals("20", query.get("size"));
    }

    @Test
    void failsClosedWhenQueryPlaceholderMissing() {
        IllegalArgumentException error =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> SyncPathExpander.expandQuery("{\"page\":\"{page}\"}", "{}"));
        assertTrue(error.getMessage().contains("page"));
    }
}
