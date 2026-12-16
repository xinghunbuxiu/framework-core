package io.framework.integration;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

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
    void contributesConnectorAndConnectionNodes() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(2, byKey.size());
        assertTrue(byKey.get(IntegrationCenterPluginProvider.CONNECTOR_CONTRIBUTION_KEY).handlers()
            .containsKey(IntegrationCenterPluginProvider.ACTION_CONNECTOR_LIST));
        assertTrue(byKey.get(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY).handlers()
            .containsKey(IntegrationCenterPluginProvider.ACTION_CONNECTION_LIST));
    }

    @Test
    void listsBuiltinConnectorsAndGetsById() {
        var handlers = contribution(IntegrationCenterPluginProvider.CONNECTOR_CONTRIBUTION_KEY).handlers();
        var listed = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTOR_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("http.rest", listed.path("items").get(0).path("connectorId").asText());

        var found = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTOR_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("connectorId", "http.rest"), auth);
        assertTrue(found.path("found").asBoolean());
        assertEquals("HTTP REST", found.path("displayName").asText());

        var missing = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTOR_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("connectorId", "missing"), auth);
        assertFalse(missing.path("found").asBoolean());
    }

    @Test
    void listsBuiltinConnectionsWithOpaqueSecretRef() {
        var handlers = contribution(IntegrationCenterPluginProvider.CONNECTION_CONTRIBUTION_KEY).handlers();
        var listed = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("demo.http.rest", listed.path("items").get(0).path("connectionId").asText());
        assertEquals("http.rest", listed.path("items").get(0).path("connectorId").asText());
        assertEquals("secret:demo-http-rest", listed.path("items").get(0).path("secretRef").asText());

        var found = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("connectionId", "demo.http.rest"), auth);
        assertTrue(found.path("found").asBoolean());
        assertEquals("Demo HTTP REST", found.path("displayName").asText());

        var missing = handlers.get(IntegrationCenterPluginProvider.ACTION_CONNECTION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("connectionId", "missing"), auth);
        assertFalse(missing.path("found").asBoolean());
    }

    private NodeContribution contribution(String key) {
        return provider.contribute(context).stream()
            .filter(contribution -> key.equals(contribution.contributionKey()))
            .findFirst()
            .orElseThrow();
    }
}
