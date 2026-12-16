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
 * Integration Center: contributes Host CONNECTOR and CONNECTION Nodes at install time.
 * Catalog actions are stubs with no external I/O and no secret materialization.
 */
public final class IntegrationCenterPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.integration";

    public static final String CONNECTOR_CONTRIBUTION_KEY = "connector";
    public static final String CONNECTOR_NODE_TYPE = "APP.io.framework.integration/CONNECTOR";
    public static final String ACTION_CONNECTOR_LIST = "integration.connector.list";
    public static final String ACTION_CONNECTOR_GET = "integration.connector.get";

    public static final String CONNECTION_CONTRIBUTION_KEY = "connection";
    public static final String CONNECTION_NODE_TYPE = "APP.io.framework.integration/CONNECTION";
    public static final String ACTION_CONNECTION_LIST = "integration.connection.list";
    public static final String ACTION_CONNECTION_GET = "integration.connection.get";

    private static final List<ConnectorDescriptor> BUILTIN_CONNECTORS = List.of(
        new ConnectorDescriptor("http.rest", "HTTP REST")
    );

    private static final List<ConnectionDescriptor> BUILTIN_CONNECTIONS = List.of(
        new ConnectionDescriptor(
            "demo.http.rest",
            "http.rest",
            "Demo HTTP REST",
            "secret:demo-http-rest")
    );

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        Objects.requireNonNull(context, "context");
        return List.of(
            new NodeContribution(CONNECTOR_CONTRIBUTION_KEY, Map.of(
                ACTION_CONNECTOR_LIST, this::listConnectors,
                ACTION_CONNECTOR_GET, this::getConnector)),
            new NodeContribution(CONNECTION_CONTRIBUTION_KEY, Map.of(
                ACTION_CONNECTION_LIST, this::listConnections,
                ACTION_CONNECTION_GET, this::getConnection))
        );
    }

    private JsonNode listConnectors(JsonNode input, AuthenticatedContext context) {
        ArrayNode items = JsonNodeFactory.instance.arrayNode();
        for (ConnectorDescriptor descriptor : BUILTIN_CONNECTORS) {
            items.add(JsonNodeFactory.instance.objectNode()
                .put("connectorId", descriptor.connectorId())
                .put("displayName", descriptor.displayName()));
        }
        return JsonNodeFactory.instance.objectNode().set("items", items);
    }

    private JsonNode getConnector(JsonNode input, AuthenticatedContext context) {
        String connectorId = input.path("connectorId").asText();
        ObjectNode output = JsonNodeFactory.instance.objectNode();
        for (ConnectorDescriptor descriptor : BUILTIN_CONNECTORS) {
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

    private JsonNode listConnections(JsonNode input, AuthenticatedContext context) {
        ArrayNode items = JsonNodeFactory.instance.arrayNode();
        for (ConnectionDescriptor descriptor : BUILTIN_CONNECTIONS) {
            items.add(connectionObject(descriptor));
        }
        return JsonNodeFactory.instance.objectNode().set("items", items);
    }

    private JsonNode getConnection(JsonNode input, AuthenticatedContext context) {
        String connectionId = input.path("connectionId").asText();
        ObjectNode output = JsonNodeFactory.instance.objectNode();
        for (ConnectionDescriptor descriptor : BUILTIN_CONNECTIONS) {
            if (descriptor.connectionId().equals(connectionId)) {
                return output.put("found", true)
                    .put("connectionId", descriptor.connectionId())
                    .put("connectorId", descriptor.connectorId())
                    .put("displayName", descriptor.displayName())
                    .put("secretRef", descriptor.secretRef());
            }
        }
        return output.put("found", false)
            .putNull("connectionId")
            .putNull("connectorId")
            .putNull("displayName")
            .putNull("secretRef");
    }

    private static ObjectNode connectionObject(ConnectionDescriptor descriptor) {
        return JsonNodeFactory.instance.objectNode()
            .put("connectionId", descriptor.connectionId())
            .put("connectorId", descriptor.connectorId())
            .put("displayName", descriptor.displayName())
            .put("secretRef", descriptor.secretRef());
    }

    private record ConnectorDescriptor(String connectorId, String displayName) {}

    private record ConnectionDescriptor(
        String connectionId,
        String connectorId,
        String displayName,
        String secretRef
    ) {}
}
