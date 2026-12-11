package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.auth.AppAuthorizationService;
import io.framework.core.gate.GateRegistry;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class AuthNodeRegistrar {
    private static final String SUBMIT = "auth.app-action-request.submit";
    private static final String REVIEW = "auth.app-action-request.review";
    private static final String REVOKE = "auth.app-action-grant.revoke";
    private static final String GET_REVIEW = "auth.app-action-request.get-review";

    private final GateRegistry gate;
    private final NodeAvailability availability;
    private final NodeRelationService relations;
    private final AppAuthorizationService authorization;
    private final ObjectMapper mapper;

    public AuthNodeRegistrar(GateRegistry gate, NodeAvailability availability,
                             NodeRelationService relations, AppAuthorizationService authorization,
                             ObjectMapper mapper) {
        this.gate = gate;
        this.availability = availability;
        this.relations = relations;
        this.authorization = authorization;
        this.mapper = mapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        if (!availability.isActive(PlatformBootstrap.AUTH_NODE_ID))
            throw new IllegalStateException("Framework Authorization Node must be active before Gate registration");
        List<NodeManifest.Entry> entries = List.of(
            entry(SUBMIT, NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.NOT_REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["actionId","manifestVersion"],
                 "properties":{"actionId":{"type":"string","minLength":1},
                               "manifestVersion":{"type":"string","minLength":1}}}
                """),
            entry(REVIEW, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["requestRelationId","decision"],
                 "properties":{"requestRelationId":{"type":"string","format":"uuid"},
                               "decision":{"type":"string","enum":["APPROVED","REJECTED"]},
                               "reason":{"type":"string","maxLength":1000}}}
                """),
            entry(REVOKE, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["grantRelationId","expectedRevision"],
                 "properties":{"grantRelationId":{"type":"string","format":"uuid"},
                               "expectedRevision":{"type":"integer","minimum":1}}}
                """),
            entry(GET_REVIEW, NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                """
                {"type":"object","additionalProperties":false,
                 "required":["requestRelationId"],
                 "properties":{"requestRelationId":{"type":"string","format":"uuid"}}}
                """)
        );
        Map<String, NodeHandler> handlers = Map.of(
            SUBMIT, (input, context) -> mapper.valueToTree(authorization.submitRequest(
                requiredText(input, "actionId"), requiredText(input, "manifestVersion"), context)),
            REVIEW, (input, context) -> mapper.valueToTree(authorization.review(
                requiredUuid(input, "requestRelationId"),
                AppAuthorizationService.Decision.valueOf(requiredText(input, "decision")),
                optionalText(input, "reason"), context)),
            REVOKE, (input, context) -> mapper.valueToTree(authorization.revokeGrant(
                requiredUuid(input, "grantRelationId"), requiredLong(input, "expectedRevision"), context)),
            GET_REVIEW, (input, context) -> mapper.valueToTree(authorization.findReview(
                requiredUuid(input, "requestRelationId"), context))
        );
        gate.register(new NodeManifest("1", PlatformBootstrap.AUTH_NODE_ID, "SYS/AUTH", entries), handlers);
        try {
            relations.ensurePlatformAdministratorActionGrant(REVIEW);
            relations.ensurePlatformAdministratorActionGrant(REVOKE);
            relations.ensurePlatformAdministratorActionGrant(GET_REVIEW);
        } catch (RuntimeException exception) {
            gate.unregister(PlatformBootstrap.AUTH_NODE_ID);
            throw new IllegalStateException("Could not provision reserved Auth administration grants", exception);
        }
    }

    private NodeManifest.Entry entry(String action, NodeManifest.Requirement client,
                                     NodeManifest.Requirement human, NodeManifest.Requirement authorization,
                                     String inputSchema) {
        return new NodeManifest.Entry(action, NodeManifest.Exposure.EXTERNAL,
            client, human, authorization, schema(inputSchema), schema("{\"type\":\"object\"}"));
    }

    private JsonNode schema(String value) {
        try { return mapper.readTree(value); }
        catch (Exception exception) { throw new IllegalStateException("Invalid built-in Auth Manifest schema", exception); }
    }

    private String requiredText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank())
            throw new IllegalArgumentException(field + " is required");
        return value.asText();
    }

    private String optionalText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        return value == null || value.isNull() ? null : requiredText(input, field);
    }

    private UUID requiredUuid(JsonNode input, String field) {
        try { return UUID.fromString(requiredText(input, field)); }
        catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(field + " must be a UUID", exception);
        }
    }

    private long requiredLong(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 1)
            throw new IllegalArgumentException(field + " must be a positive integer");
        return value.longValue();
    }
}
