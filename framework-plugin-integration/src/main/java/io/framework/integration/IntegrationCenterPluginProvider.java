package io.framework.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Integration Center first slice: contributes a Host CONNECTOR Node at install time.
 * Catalog actions are stubs with no external I/O; live connectors come in later slices.
 */
public final class IntegrationCenterPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.integration";
    public static final String CONTRIBUTION_KEY = "connector";
    public static final String NODE_TYPE = "APP.io.framework.integration/CONNECTOR";
    public static final String ACTION_LIST = "integration.connector.list";
    public static final String ACTION_GET = "integration.connector.get";

    private static final List<ConnectorDescriptor> BUILTIN = List.of(
        new ConnectorDescriptor("http.rest", "HTTP REST")
    );

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        Objects.requireNonNull(context, "context");
        return List.of(new NodeContribution(CONTRIBUTION_KEY, Map.of(
            ACTION_LIST, this::listConnectors,
            ACTION_GET, this::getConnector
        )));
    }

    private JsonNode listConnectors(JsonNode input, AuthenticatedContext context) {
        ArrayNode items = JsonNodeFactory.instance.arrayNode();
        for (ConnectorDescriptor descriptor : BUILTIN) {
            items.add(JsonNodeFactory.instance.objectNode()
                .put("connectorId", descriptor.connectorId())
                .put("displayName", descriptor.displayName()));
        }
        return JsonNodeFactory.instance.objectNode().set("items", items);
    }

    private JsonNode getConnector(JsonNode input, AuthenticatedContext context) {
        String connectorId = input.path("connectorId").asText();
        ObjectNode output = JsonNodeFactory.instance.objectNode();
        for (ConnectorDescriptor descriptor : BUILTIN) {
            if (descriptor.connectorId().equals(connectorId)) {
                return output.put("found", true)
                    .put("connectorId", descriptor.connectorId())
                    .put("displayName", descriptor.displayName());
            }
        }
        return output.put("found", false)
            .putNull("connectorId")
            .putNull("displayName");
    }

    private record ConnectorDescriptor(String connectorId, String displayName) {}
}
