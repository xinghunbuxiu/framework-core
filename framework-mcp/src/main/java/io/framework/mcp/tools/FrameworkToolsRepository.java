package io.framework.mcp.tools;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.mcp.gate.ActionCatalog;
import io.framework.mcp.gate.GateClient;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.TextContent;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.server.McpRequestContext;
import io.modelcontextprotocol.modern.server.McpSyncResponse;
import io.modelcontextprotocol.modern.server.feature.McpSyncTool;
import io.modelcontextprotocol.modern.server.feature.McpSyncToolRepository;
import io.modelcontextprotocol.modern.server.feature.ToolsPage;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class FrameworkToolsRepository implements McpSyncToolRepository {
    private static final String JSON_SCHEMA_OBJECT_TYPE = "object";
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {};

    private final GateClient gate;
    private final ObjectMapper mapper;

    public FrameworkToolsRepository(GateClient gate, ObjectMapper mapper) {
        this.gate = gate;
        this.mapper = mapper;
    }

    @Override
    public ToolsPage list(McpRequestContext context, String cursor) {
        if (cursor != null && !cursor.isBlank())
            throw new IllegalArgumentException(
                    "Framework Gate action catalog does not support pagination");
        return ToolsPage.of(
                catalog(context).actions().stream()
                        .filter(this::supported)
                        .map(this::definition)
                        .toList());
    }

    @Override
    public McpSyncTool find(McpRequestContext context, String name) {
        ActionCatalog.ActionDescriptor action =
                catalog(context).actions().stream()
                        .filter(this::supported)
                        .filter(candidate -> candidate.action().equals(name))
                        .findFirst()
                        .orElse(null);
        if (action == null) return null;

        return McpSyncTool.of(
                definition(action),
                (callContext, request) -> {
                    McpTransportContext transport = callContext.transportContext();
                    String serviceAuthorization = value(transport, "serviceAuthorization");
                    String oauthAccessToken = value(transport, "oauthAccessToken");
                    String correlationId = value(transport, "correlationId");
                    JsonNode input =
                            mapper.valueToTree(
                                    request.arguments() == null ? Map.of() : request.arguments());
                    try {
                        String delegatedHumanAuthorization =
                                gate.delegateHuman(
                                        oauthAccessToken,
                                        value(transport, "resourceUri"),
                                        serviceAuthorization);
                        JsonNode output =
                                gate.invoke(
                                        action,
                                        input,
                                        serviceAuthorization,
                                        delegatedHumanAuthorization,
                                        correlationId);
                        CallToolResult.Builder result = CallToolResult.builder();
                        if (output != null && output.isObject())
                            result.structuredContent(mapper.convertValue(output, JSON_OBJECT));
                        result.addContent(
                                TextContent.builder(output == null ? "null" : output.toString())
                                        .build());
                        return McpSyncResponse.result(result.build());
                    } catch (RestClientResponseException exception) {
                        return toolError(
                                "Framework Gate rejected the action (HTTP "
                                        + exception.getStatusCode().value()
                                        + ")");
                    } catch (RestClientException exception) {
                        return toolError("Framework Gate is unavailable (HTTP 502)");
                    }
                });
    }

    private boolean supported(ActionCatalog.ActionDescriptor action) {
        // The built-in MCP identity authenticates the transport and HUMAN delegation only.
        // SERVICE actions belong to a concrete business App and must never run as framework.mcp.
        return action.requiresHuman() && !action.requiresService();
    }

    private Tool definition(ActionCatalog.ActionDescriptor action) {
        Map<String, Object> inputSchema = mapper.convertValue(action.inputSchema(), JSON_OBJECT);
        Tool.Builder builder =
                Tool.builder(action.action(), inputSchema)
                        .description("Framework Gate action " + action.action());
        JsonNode outputSchema = action.outputSchema();
        if (outputSchema != null
                && outputSchema.isObject()
                && JSON_SCHEMA_OBJECT_TYPE.equals(outputSchema.path("type").asText()))
            builder.outputSchema(mapper.convertValue(outputSchema, JSON_OBJECT));
        return builder.build();
    }

    private ActionCatalog catalog(McpRequestContext context) {
        Object value = context.transportContext().get("actionCatalog");
        if (!(value instanceof ActionCatalog catalog))
            throw new IllegalStateException(
                    "Authenticated Gate action catalog is missing from the MCP request context");
        return catalog;
    }

    private String value(McpTransportContext context, String key) {
        Object value = context.get(key);
        return value instanceof String text ? text : null;
    }

    private McpSyncResponse<io.modelcontextprotocol.modern.McpSchema.CallToolOutcome> toolError(
            String message) {
        return McpSyncResponse.result(
                CallToolResult.builder()
                        .isError(true)
                        .addContent(TextContent.builder(message).build())
                        .build());
    }
}
