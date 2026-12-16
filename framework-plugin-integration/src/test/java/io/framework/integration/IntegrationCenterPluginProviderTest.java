package io.framework.integration;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IntegrationCenterPluginProviderTest {
    private final IntegrationCenterPluginProvider provider = new IntegrationCenterPluginProvider();
    private final PluginContext context = new PluginContext() {
        @Override public <T> T service(String serviceId, Class<T> serviceContract) { return null; }
        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesConnectorNodeHandlers() {
        var contributions = provider.contribute(context);
        assertEquals(1, contributions.size());
        assertEquals(IntegrationCenterPluginProvider.CONTRIBUTION_KEY,
            contributions.iterator().next().contributionKey());
        assertTrue(contributions.iterator().next().handlers()
            .containsKey(IntegrationCenterPluginProvider.ACTION_LIST));
        assertTrue(contributions.iterator().next().handlers()
            .containsKey(IntegrationCenterPluginProvider.ACTION_GET));
    }

    @Test
    void listsBuiltinConnectorsAndGetsById() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var listed = handlers.get(IntegrationCenterPluginProvider.ACTION_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("http.rest", listed.path("items").get(0).path("connectorId").asText());

        var found = handlers.get(IntegrationCenterPluginProvider.ACTION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("connectorId", "http.rest"), auth);
        assertTrue(found.path("found").asBoolean());
        assertEquals("HTTP REST", found.path("displayName").asText());

        var missing = handlers.get(IntegrationCenterPluginProvider.ACTION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("connectorId", "missing"), auth);
        assertFalse(missing.path("found").asBoolean());
    }
}
