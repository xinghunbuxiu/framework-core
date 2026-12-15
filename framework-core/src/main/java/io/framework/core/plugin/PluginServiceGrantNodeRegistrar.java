package io.framework.core.plugin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.auth.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.node.NodeCodes;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Exposes the narrow platform-owned plugin service grant lifecycle through Gate.
 * Every handler repeats the Platform Administrator check after Gate authorization.
 */
@Component
public final class PluginServiceGrantNodeRegistrar {

    private final GateRegistry gate;
    private final PluginServiceGrantService grants;
    private final PlatformAdministratorGuard administrators;
    private final ObjectMapper mapper;

    public PluginServiceGrantNodeRegistrar(GateRegistry gate, PluginServiceGrantService grants,
                                           PlatformAdministratorGuard administrators,
                                           ObjectMapper mapper) {
        this.gate = gate;
        this.grants = grants;
        this.administrators = administrators;
        this.mapper = mapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        List<NodeManifest.Entry> entries = List.of(
            entry(NodeCodes.PLUGIN_SERVICE_GRANT_CREATE, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","contractVersion"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "contractVersion":{"type":"string","minLength":1,"maxLength":64}}}
                """),
            entry(NodeCodes.PLUGIN_SERVICE_GRANT_REVOKE, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","expectedRevision"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(NodeCodes.PLUGIN_SERVICE_GRANT_REGRANT, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId","contractVersion","expectedRevision"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200},
                   "contractVersion":{"type":"string","minLength":1,"maxLength":64},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(NodeCodes.PLUGIN_SERVICE_GRANT_GET, """
                {"type":"object","additionalProperties":false,
                 "required":["pluginId","serviceId"],
                 "properties":{"pluginId":{"type":"string","minLength":1,"maxLength":200},
                   "serviceId":{"type":"string","minLength":1,"maxLength":200}}}
                """)
        );

        Map<String, NodeHandler> handlers = Map.of(
            NodeCodes.PLUGIN_SERVICE_GRANT_CREATE, admin((input, context) -> mapper.valueToTree(grants.grant(
                requiredText(input, "pluginId"), requiredText(input, "serviceId"),
                requiredText(input, "contractVersion"), context))),
            NodeCodes.PLUGIN_SERVICE_GRANT_REVOKE, admin((input, context) -> mapper.valueToTree(grants.revoke(
                requiredText(input, "pluginId"), requiredText(input, "serviceId"),
                requiredLong(input, "expectedRevision"), context))),
            NodeCodes.PLUGIN_SERVICE_GRANT_REGRANT, admin((input, context) -> mapper.valueToTree(grants.regrant(
                requiredText(input, "pluginId"), requiredText(input, "serviceId"),
                requiredText(input, "contractVersion"), requiredLong(input, "expectedRevision"), context))),
            NodeCodes.PLUGIN_SERVICE_GRANT_GET, admin((input, context) -> mapper.valueToTree(grants.findRequired(
                requiredText(input, "pluginId"), requiredText(input, "serviceId"), context)))
        );

        gate.register(new NodeManifest("1", PlatformBootstrap.PLUGIN_NODE_ID, "SYS/PLUGIN", entries), handlers);
    }

    public static List<String> administrativeActionIds() {
        return NodeCodes.pluginServiceGrantActionIds();
    }

    private NodeHandler admin(NodeHandler operation) {
        return (input, context) -> {
            administrators.requireHumanAdministrator(context);
            return operation.handle(input, context);
        };
    }

    private NodeManifest.Entry entry(String action, String inputSchema) {
        return new NodeManifest.Entry(action, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.REQUIRED, schema(inputSchema), grantSchema());
    }

    private JsonNode schema(String value) {
        try {
            return mapper.readTree(value);
        } catch (Exception exception) {
            throw new IllegalStateException("Invalid Plugin service grant Manifest schema", exception);
        }
    }

    private JsonNode grantSchema() {
        return schema("""
            {"type":"object","additionalProperties":false,
             "required":["pluginId","serviceId","contractVersion","status","revision",
                         "grantedAt","revokedAt","updatedAt"],
             "properties":{
               "pluginId":{"type":"string"},"serviceId":{"type":"string"},
               "contractVersion":{"type":"string"},"status":{"type":"string","enum":["GRANTED","NodeCodes.PLUGIN_SERVICE_GRANT_REVOKED"]},
               "revision":{"type":"integer"},
               "grantedAt":{"type":["string","null"],"format":"date-time"},
               "revokedAt":{"type":["string","null"],"format":"date-time"},
               "updatedAt":{"type":["string","null"],"format":"date-time"}}}
            """);
    }

    private String requiredText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank())
            throw new IllegalArgumentException(field + " is required");
        return value.asText();
    }

    private long requiredLong(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1)
            throw new IllegalArgumentException(field + " must be a positive integer");
        return value.longValue();
    }
}
