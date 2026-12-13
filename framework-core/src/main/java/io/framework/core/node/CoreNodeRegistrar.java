package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.auth.PlatformAdministratorGuard;
import io.framework.core.observability.RuntimeEventRepository;
import io.framework.core.observability.DatabaseDiagnosticsService;
import io.framework.core.gate.GateRegistry;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Exposes platform registry administration only through the protected Gate boundary.
 * The Platform Administrator check is repeated in each handler after Gate's exact-action
 * authorization so a grant to another role can never confer platform administration.
 */
@Component
public class CoreNodeRegistrar {
    private static final String NODE_CREATE = "core.node.create";
    private static final String NODE_GET = "core.node.get";
    private static final String NODE_UPDATE = "core.node.update";
    private static final String NODE_ACTIVATE = "core.node.activate";
    private static final String NODE_ARCHIVE = "core.node.archive";
    private static final String NODE_DELETE = "core.node.delete";
    private static final String NODE_LIST = "core.node.list";
    private static final String APP_REGISTER = "core.app.register";
    private static final String APP_LIST = "core.app.list";
    private static final String RUNTIME_EVENT_LIST = "core.runtime-event.list";
    private static final String DATABASE_DIAGNOSTICS = "core.database.diagnostics";

    private static final String TYPE_CREATE = "core.node-type.create";
    private static final String TYPE_GET = "core.node-type.get";
    private static final String TYPE_UPDATE = "core.node-type.update";
    private static final String TYPE_RETIRE = "core.node-type.retire";
    private static final String TYPE_LIST = "core.node-type.list";

    private static final String ATTR_GET = "core.node-attributes.get";
    private static final String ATTR_REPLACE = "core.node-attributes.replace";
    private static final String ATTR_PATCH = "core.node-attributes.patch";
    private static final String ATTR_CLEAR = "core.node-attributes.clear";
    private static final String ATTR_BATCH_GET = "core.node-attributes.batch-get";

    private final GateRegistry gate;
    private final NodeAvailability availability;
    private final NodeService nodes;
    private final NodeTypeService nodeTypes;
    private final NodeAttrService attributes;
    private final AppRegistryService apps;
    private final RuntimeEventRepository runtimeEvents;
    private final DatabaseDiagnosticsService databaseDiagnostics;
    private final PlatformAdministratorGuard administrators;
    private final ObjectMapper mapper;

    public CoreNodeRegistrar(GateRegistry gate, NodeAvailability availability,
                             NodeService nodes, NodeTypeService nodeTypes,
                             NodeAttrService attributes, AppRegistryService apps,
                             RuntimeEventRepository runtimeEvents, DatabaseDiagnosticsService databaseDiagnostics,
                             PlatformAdministratorGuard administrators, ObjectMapper mapper) {
        this.gate = gate;
        this.availability = availability;
        this.nodes = nodes;
        this.nodeTypes = nodeTypes;
        this.attributes = attributes;
        this.apps = apps;
        this.runtimeEvents = runtimeEvents;
        this.databaseDiagnostics = databaseDiagnostics;
        this.administrators = administrators;
        this.mapper = mapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        if (!availability.isActive(PlatformBootstrap.PLATFORM_NODE_ID))
            throw new IllegalStateException("Platform root Node must be active before Core administration Gate registration");

        List<NodeManifest.Entry> entries = List.of(
            entry(NODE_CREATE, """
                {"type":"object","additionalProperties":false,
                 "required":["typeId","ownerNodeId","parentNodeId","name"],
                 "properties":{
                   "typeId":{"type":"string","format":"uuid"},
                   "ownerNodeId":{"type":"string","format":"uuid"},
                   "parentNodeId":{"type":"string","format":"uuid"},
                   "name":{"type":"string","minLength":1,"maxLength":200},
                   "description":{"type":["string","null"]},
                   "attributes":{"type":"object"}}}
                """, nodeViewSchema()),
            entry(NODE_GET, uuidInput("id"), nodeViewSchema()),
            entry(NODE_UPDATE, """
                {"type":"object","additionalProperties":false,
                 "required":["id","name","expectedRevision"],
                 "properties":{"id":{"type":"string","format":"uuid"},
                   "name":{"type":"string","minLength":1,"maxLength":200},
                   "description":{"type":["string","null"]},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """, nodeViewSchema()),
            entry(NODE_ACTIVATE, transitionInput("id"), nodeViewSchema()),
            entry(NODE_ARCHIVE, transitionInput("id"), nodeViewSchema()),
            entry(NODE_DELETE, transitionInput("id"), flagSchema("deleted")),
            entry(NODE_LIST, """
                {"type":"object","additionalProperties":false,
                 "required":["page","size"],
                 "properties":{"parentId":{"type":"string","format":"uuid"},
                   "typeId":{"type":"string","format":"uuid"},
                   "status":{"type":"string","enum":["PENDING","ACTIVE","ARCHIVED","DELETED"]},
                   "page":{"type":"integer","minimum":0},
                   "size":{"type":"integer","minimum":1,"maximum":200}}}
                """, nodePageSchema()),
            entry(APP_REGISTER, """
                {"type":"object","additionalProperties":false,
                 "required":["appName","instanceName","identityName"],
                 "properties":{"appName":{"type":"string","minLength":1,"maxLength":200},
                   "instanceName":{"type":"string","minLength":1,"maxLength":200},
                   "identityName":{"type":"string","minLength":1,"maxLength":200},
                   "description":{"type":["string","null"],"maxLength":1000}}}
                """, """
                {"type":"object","additionalProperties":false,
                 "required":["appNodeId","instanceNodeId","identityNodeId","appName","instanceName","identityName","relationIds"],
                 "properties":{"appNodeId":{"type":"string","format":"uuid"},
                   "instanceNodeId":{"type":"string","format":"uuid"},
                   "identityNodeId":{"type":"string","format":"uuid"},
                   "appName":{"type":"string"},"instanceName":{"type":"string"},"identityName":{"type":"string"},
                   "relationIds":{"type":"array","minItems":3,"maxItems":3,"items":{"type":"string","format":"uuid"}}}}
                """),
            entry(APP_LIST, """
                {"type":"object","additionalProperties":false,
                 "required":["page","size"],
                 "properties":{"page":{"type":"integer","minimum":0},"size":{"type":"integer","minimum":1,"maximum":200}}}
                """, nodePageSchema()),
            entry(RUNTIME_EVENT_LIST, """
                {"type":"object","additionalProperties":false,
                 "required":["page","size"],
                 "properties":{
                   "correlationId":{"type":"string","format":"uuid"},
                   "eventType":{"type":"string","minLength":1,"maxLength":100},
                   "severity":{"type":"string","enum":["TRACE","DEBUG","INFO","WARN","ERROR"]},
                   "outcome":{"type":"string","enum":["STARTED","SUCCEEDED","REJECTED","FAILED","OBSERVED"]},
                   "occurredFrom":{"type":"string","format":"date-time"},
                   "occurredUntil":{"type":"string","format":"date-time"},
                   "page":{"type":"integer","minimum":0},
                   "size":{"type":"integer","minimum":1,"maximum":100}}}
                """, runtimeEventPageSchema()),
            entry(DATABASE_DIAGNOSTICS, """
                {"type":"object","additionalProperties":false}
                """, databaseDiagnosticsSchema()),

            entry(TYPE_CREATE, """
                {"type":"object","additionalProperties":false,
                 "required":["namespace","code","name","attributesSchema","relationRules","lifecycleRules","parentRules"],
                 "properties":{
                   "namespace":{"type":"string","pattern":"^APP\\\\.[a-z0-9][a-z0-9_-]*(\\\\.[a-z0-9][a-z0-9_-]*)*$","maxLength":160},
                   "code":{"type":"string","pattern":"^[A-Z][A-Z0-9_]{0,119}$"},
                   "name":{"type":"string","minLength":1,"maxLength":200},
                   "attributesSchema":{"type":"object"},
                   "relationRules":{"type":"object"},
                   "lifecycleRules":{"type":"object"},
                   "parentRules":{"type":"object"},
                   "description":{"type":["string","null"]}}}
                """, nodeTypeViewSchema()),
            entry(TYPE_GET, uuidInput("id"), nodeTypeViewSchema()),
            entry(TYPE_UPDATE, """
                {"type":"object","additionalProperties":false,
                 "required":["id","name","attributesSchema","relationRules","lifecycleRules","parentRules","expectedRevision"],
                 "properties":{"id":{"type":"string","format":"uuid"},
                   "name":{"type":"string","minLength":1,"maxLength":200},
                   "attributesSchema":{"type":"object"},
                   "relationRules":{"type":"object"},
                   "lifecycleRules":{"type":"object"},
                   "parentRules":{"type":"object"},
                   "description":{"type":["string","null"]},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """, nodeTypeViewSchema()),
            entry(TYPE_RETIRE, transitionInput("id"), flagSchema("retired")),
            entry(TYPE_LIST, """
                {"type":"object","additionalProperties":false,
                 "required":["page","size"],
                 "properties":{"namespace":{"type":"string","minLength":1},
                   "status":{"type":"string","enum":["ACTIVE","RETIRED"]},
                   "page":{"type":"integer","minimum":0},
                   "size":{"type":"integer","minimum":1,"maximum":200}}}
                """, nodeTypePageSchema()),

            entry(ATTR_GET, uuidInput("nodeId"), nodeAttrViewSchema()),
            entry(ATTR_REPLACE, """
                {"type":"object","additionalProperties":false,
                 "required":["nodeId","attributes","expectedVersion"],
                 "properties":{"nodeId":{"type":"string","format":"uuid"},
                   "attributes":{"type":"object"},
                   "expectedVersion":{"type":"integer","minimum":1}}}
                """, nodeAttrViewSchema()),
            entry(ATTR_PATCH, """
                {"type":"object","additionalProperties":false,
                 "required":["nodeId","patch","expectedVersion"],
                 "properties":{"nodeId":{"type":"string","format":"uuid"},
                   "patch":{"type":"object"},
                   "expectedVersion":{"type":"integer","minimum":1}}}
                """, nodeAttrViewSchema()),
            entry(ATTR_CLEAR, """
                {"type":"object","additionalProperties":false,
                 "required":["nodeId","expectedVersion"],
                 "properties":{"nodeId":{"type":"string","format":"uuid"},
                   "expectedVersion":{"type":"integer","minimum":1}}}
                """, nodeAttrViewSchema()),
            entry(ATTR_BATCH_GET, """
                {"type":"object","additionalProperties":false,
                 "required":["nodeIds"],
                 "properties":{"nodeIds":{"type":"array","minItems":1,"maxItems":200,
                   "items":{"type":"string","format":"uuid"}}}}
                """, nodeAttrBatchSchema())
        );

        Map<String, NodeHandler> handlers = Map.ofEntries(
            Map.entry(NODE_CREATE, admin((input, context) -> mapper.valueToTree(nodes.create(
                new NodeDtos.CreateRequest(requiredUuid(input, "typeId"),
                    requiredUuid(input, "ownerNodeId"), requiredUuid(input, "parentNodeId"),
                    requiredText(input, "name"), optionalText(input, "description"),
                    optionalObject(input, "attributes")))))),
            Map.entry(NODE_GET, admin((input, context) -> mapper.valueToTree(
                nodes.get(requiredUuid(input, "id"))))),
            Map.entry(NODE_UPDATE, admin((input, context) -> mapper.valueToTree(nodes.update(
                requiredUuid(input, "id"),
                new NodeDtos.UpdateRequest(requiredText(input, "name"), optionalText(input, "description"),
                    requiredLong(input, "expectedRevision")))))),
            Map.entry(NODE_ACTIVATE, admin((input, context) -> mapper.valueToTree(
                nodes.activatePending(requiredUuid(input, "id"), requiredLong(input, "expectedRevision"))))),
            Map.entry(NODE_ARCHIVE, admin((input, context) -> mapper.valueToTree(
                nodes.archive(requiredUuid(input, "id"), requiredLong(input, "expectedRevision"))))),
            Map.entry(NODE_DELETE, admin((input, context) -> {
                nodes.delete(requiredUuid(input, "id"), requiredLong(input, "expectedRevision"));
                return flag("deleted");
            })),
            Map.entry(NODE_LIST, admin((input, context) -> mapper.valueToTree(nodes.list(
                optionalUuid(input, "parentId"), optionalUuid(input, "typeId"),
                optionalText(input, "status"), requiredInt(input, "page"), requiredInt(input, "size"))))),
            Map.entry(APP_REGISTER, admin((input, context) -> mapper.valueToTree(apps.register(
                requiredText(input, "appName"), requiredText(input, "instanceName"),
                requiredText(input, "identityName"), optionalText(input, "description"))))),
            Map.entry(APP_LIST, admin((input, context) -> mapper.valueToTree(
                apps.list(requiredInt(input, "page"), requiredInt(input, "size"))))),
            Map.entry(RUNTIME_EVENT_LIST, admin((input, context) -> mapper.valueToTree(
                runtimeEvents.findAll(new RuntimeEventRepository.EventFilter(
                    optionalUuid(input, "correlationId"), optionalText(input, "eventType"),
                    optionalText(input, "severity"), optionalText(input, "outcome"),
                    optionalDateTime(input, "occurredFrom"), optionalDateTime(input, "occurredUntil")),
                    requiredInt(input, "page"), requiredInt(input, "size"))))),
            Map.entry(DATABASE_DIAGNOSTICS, admin((input, context) ->
                mapper.valueToTree(databaseDiagnostics.inspect()))),

            Map.entry(TYPE_CREATE, admin((input, context) -> mapper.valueToTree(nodeTypes.create(
                new NodeTypeDtos.CreateRequest(requiredText(input, "namespace"), requiredText(input, "code"),
                    requiredText(input, "name"), PlatformBootstrap.PLATFORM_NODE_ID,
                    requiredObject(input, "attributesSchema"), requiredObject(input, "relationRules"),
                    requiredObject(input, "lifecycleRules"), requiredObject(input, "parentRules"),
                    optionalText(input, "description")))))),
            Map.entry(TYPE_GET, admin((input, context) -> mapper.valueToTree(
                nodeTypes.get(requiredUuid(input, "id"))))),
            Map.entry(TYPE_UPDATE, admin((input, context) -> mapper.valueToTree(nodeTypes.update(
                requiredUuid(input, "id"),
                new NodeTypeDtos.UpdateRequest(requiredText(input, "name"),
                    requiredObject(input, "attributesSchema"), requiredObject(input, "relationRules"),
                    requiredObject(input, "lifecycleRules"), requiredObject(input, "parentRules"),
                    optionalText(input, "description"), requiredLong(input, "expectedRevision")))))),
            Map.entry(TYPE_RETIRE, admin((input, context) -> {
                nodeTypes.retire(requiredUuid(input, "id"), requiredLong(input, "expectedRevision"));
                return flag("retired");
            })),
            Map.entry(TYPE_LIST, admin((input, context) -> mapper.valueToTree(nodeTypes.list(
                optionalText(input, "namespace"), optionalText(input, "status"),
                requiredInt(input, "page"), requiredInt(input, "size"))))),

            Map.entry(ATTR_GET, admin((input, context) -> mapper.valueToTree(
                attributes.get(requiredUuid(input, "nodeId"))))),
            Map.entry(ATTR_REPLACE, admin((input, context) -> mapper.valueToTree(attributes.replace(
                requiredUuid(input, "nodeId"),
                new NodeAttrDtos.ReplaceRequest(requiredObject(input, "attributes"),
                    requiredLong(input, "expectedVersion")))))),
            Map.entry(ATTR_PATCH, admin((input, context) -> mapper.valueToTree(attributes.patch(
                requiredUuid(input, "nodeId"),
                new NodeAttrDtos.PatchRequest(requiredObject(input, "patch"),
                    requiredLong(input, "expectedVersion")))))),
            Map.entry(ATTR_CLEAR, admin((input, context) -> mapper.valueToTree(
                attributes.clear(requiredUuid(input, "nodeId"), requiredLong(input, "expectedVersion"))))),
            Map.entry(ATTR_BATCH_GET, admin((input, context) -> mapper.valueToTree(attributes.batchGet(
                requiredUuidList(input, "nodeIds")))))
        );

        gate.register(new NodeManifest("1", PlatformBootstrap.PLATFORM_NODE_ID, "SYS/PLATFORM", entries), handlers);
    }

    public static List<String> administrativeActionIds() {
        return List.of(NODE_CREATE, NODE_GET, NODE_UPDATE, NODE_ACTIVATE, NODE_ARCHIVE, NODE_DELETE, NODE_LIST,
            APP_REGISTER, APP_LIST, RUNTIME_EVENT_LIST, DATABASE_DIAGNOSTICS, TYPE_CREATE, TYPE_GET, TYPE_UPDATE, TYPE_RETIRE, TYPE_LIST,
            ATTR_GET, ATTR_REPLACE, ATTR_PATCH, ATTR_CLEAR, ATTR_BATCH_GET);
    }

    private NodeHandler admin(NodeHandler operation) {
        return (input, context) -> {
            administrators.requireHumanAdministrator(context);
            return operation.handle(input, context);
        };
    }

    private NodeManifest.Entry entry(String action, String inputSchema, String outputSchema) {
        return new NodeManifest.Entry(action, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.REQUIRED, schema(inputSchema), schema(outputSchema));
    }

    private String uuidInput(String field) {
        return """
            {"type":"object","additionalProperties":false,"required":["%s"],
             "properties":{"%s":{"type":"string","format":"uuid"}}}
            """.formatted(field, field);
    }

    private String transitionInput(String field) {
        return """
            {"type":"object","additionalProperties":false,"required":["%s","expectedRevision"],
             "properties":{"%s":{"type":"string","format":"uuid"},
               "expectedRevision":{"type":"integer","minimum":1}}}
            """.formatted(field, field);
    }

    private JsonNode schema(String value) {
        try { return mapper.readTree(value); }
        catch (Exception exception) {
            throw new IllegalStateException("Invalid built-in Core administration Manifest schema", exception);
        }
    }

    private String nodeViewSchema() {
        return """
            {"type":"object","additionalProperties":false,
             "required":["id","typeId","name","status","ownerNodeId","parentNodeId","description","revision",
                         "createdAt","updatedAt","archivedAt","archivedFromStatus"],
             "properties":{
               "id":{"type":"string","format":"uuid"},
               "typeId":{"type":"string","format":"uuid"},
               "name":{"type":"string"},
               "status":{"type":"string"},
               "ownerNodeId":{"type":"string","format":"uuid"},
               "parentNodeId":{"type":["string","null"]},
               "description":{"type":["string","null"]},
               "revision":{"type":"integer"},
               "createdAt":{"type":"string","format":"date-time"},
               "updatedAt":{"type":"string","format":"date-time"},
               "archivedAt":{"type":["string","null"]},
               "archivedFromStatus":{"type":["string","null"]}}}
            """;
    }

    private String nodePageSchema() {
        return """
            {"type":"object","additionalProperties":false,"required":["items","page","size","total"],
             "properties":{"items":{"type":"array","items":%s},
               "page":{"type":"integer"},"size":{"type":"integer"},"total":{"type":"integer"}}}
            """.formatted(nodeViewSchema());
    }


    private String databaseDiagnosticsSchema() {
        return """
            {"type":"object","additionalProperties":false,
             "required":["connection","migrations","tables","rowCounts"],
             "properties":{
               "connection":{"type":"object","required":["connected","failureCode"],
                 "properties":{"connected":{"type":"boolean"},
                   "databaseProduct":{"type":["string","null"]},
                   "databaseVersion":{"type":["string","null"]},
                   "schema":{"type":["string","null"]},
                   "serverTime":{"type":["string","null"],"format":"date-time"},
                   "failureCode":{"type":["string","null"]}}},
               "migrations":{"type":"object","required":["successfulCount","failedCount","recent"],
                 "properties":{"latestSuccessfulVersion":{"type":["string","null"]},
                   "successfulCount":{"type":"integer"},"failedCount":{"type":"integer"},
                   "recent":{"type":"array","items":{"type":"object",
                     "required":["description","type","script","success"],
                     "properties":{"version":{"type":["string","null"]},
                       "description":{"type":"string"},"type":{"type":"string"},
                       "script":{"type":"string"},
                       "installedAt":{"type":["string","null"],"format":"date-time"},
                       "success":{"type":"boolean"}}}}}},
               "tables":{"type":"array","items":{"type":"object",
                 "required":["name","indexes"],"properties":{"name":{"type":"string"},
                   "indexes":{"type":"array","items":{"type":"string"}}}}},
               "rowCounts":{"type":"array","items":{"type":"object",
                 "required":["table","count"],"properties":{"table":{"type":"string"},
                   "count":{"type":"integer"}}}}}}
            """;
    }

    private String runtimeEventPageSchema() {
        return """
            {"type":"object","additionalProperties":false,
             "required":["items","page","size","total"],
             "properties":{"items":{"type":"array","items":{
               "type":"object","additionalProperties":false,
               "required":["id","occurredAt","eventType","severity","correlationId","component",
                 "operation","outcome","reasonCode","httpStatus","durationMs","humanNodeId",
                 "appNodeId","serviceIdentityNodeId","diagnosticMessage"],
               "properties":{
                 "id":{"type":"string","format":"uuid"},
                 "occurredAt":{"type":"string","format":"date-time"},
                 "eventType":{"type":"string"},"severity":{"type":"string"},
                 "correlationId":{"type":"string","format":"uuid"},
                 "parentCorrelationId":{"type":["string","null"],"format":"uuid"},
                 "component":{"type":"string"},"operation":{"type":"string"},
                 "outcome":{"type":"string"},
                 "reasonCode":{"type":["string","null"]},
                 "httpStatus":{"type":["integer","null"]},
                 "durationMs":{"type":["integer","null"]},
                 "humanNodeId":{"type":["string","null"],"format":"uuid"},
                 "appNodeId":{"type":["string","null"],"format":"uuid"},
                 "serviceIdentityNodeId":{"type":["string","null"],"format":"uuid"},
                 "diagnosticMessage":{"type":["string","null"]}}}},
               "page":{"type":"integer"},"size":{"type":"integer"},"total":{"type":"integer"}}}
            """;
    }

    private String nodeTypeViewSchema() {
        return """
            {"type":"object","additionalProperties":false,
             "required":["id","namespace","code","name","registeredByNodeId","status","schemaVersion",
                         "attributesSchema","relationRules","lifecycleRules","parentRules","description",
                         "revision","createdAt","updatedAt"],
             "properties":{
               "id":{"type":"string","format":"uuid"},
               "namespace":{"type":"string"},"code":{"type":"string"},"name":{"type":"string"},
               "registeredByNodeId":{"type":"string","format":"uuid"},"status":{"type":"string"},
               "schemaVersion":{"type":"integer"},
               "attributesSchema":{"type":"object"},"relationRules":{"type":"object"},
               "lifecycleRules":{"type":"object"},"parentRules":{"type":"object"},
               "description":{"type":["string","null"]},"revision":{"type":"integer"},
               "createdAt":{"type":"string","format":"date-time"},
               "updatedAt":{"type":"string","format":"date-time"}}}
            """;
    }

    private String nodeTypePageSchema() {
        return """
            {"type":"object","additionalProperties":false,"required":["items","page","size","total"],
             "properties":{"items":{"type":"array","items":%s},
               "page":{"type":"integer"},"size":{"type":"integer"},"total":{"type":"integer"}}}
            """.formatted(nodeTypeViewSchema());
    }

    private String nodeAttrViewSchema() {
        return """
            {"type":"object","additionalProperties":false,
             "required":["nodeId","attributes","version","updatedAt"],
             "properties":{"nodeId":{"type":"string","format":"uuid"},
               "attributes":{"type":"object"},"version":{"type":"integer"},
               "updatedAt":{"type":"string","format":"date-time"}}}
            """;
    }

    private String nodeAttrBatchSchema() {
        return """
            {"type":"object","additionalProperties":false,"required":["items"],
             "properties":{"items":{"type":"array","items":%s}}}
            """.formatted(nodeAttrViewSchema());
    }

    private String flagSchema(String field) {
        return """
            {"type":"object","additionalProperties":false,"required":["%s"],
             "properties":{"%s":{"type":"boolean"}}}
            """.formatted(field, field);
    }

    private JsonNode flag(String field) {
        return mapper.createObjectNode().put(field, true);
    }

    private String requiredText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isTextual() || value.asText().isBlank())
            throw new IllegalArgumentException(field + " is required");
        return value.asText();
    }

    private String optionalText(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw new IllegalArgumentException(field + " must be text");
        return value.asText();
    }

    private UUID requiredUuid(JsonNode input, String field) {
        try { return UUID.fromString(requiredText(input, field)); }
        catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(field + " must be a UUID", exception);
        }
    }

    private UUID optionalUuid(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isTextual()) throw new IllegalArgumentException(field + " must be a UUID");
        try { return UUID.fromString(value.asText()); }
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

    private java.time.OffsetDateTime optionalDateTime(JsonNode input, String field) {
        String value = optionalText(input, field);
        if (value == null) return null;
        try { return java.time.OffsetDateTime.parse(value); }
        catch (java.time.format.DateTimeParseException exception) {
            throw new IllegalArgumentException(field + " must be an ISO-8601 date-time", exception);
        }
    }

    private int requiredInt(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0)
            throw new IllegalArgumentException(field + " must be a non-negative integer");
        return value.intValue();
    }

    private JsonNode requiredObject(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || !value.isObject())
            throw new IllegalArgumentException(field + " must be a JSON object");
        return value;
    }

    private JsonNode optionalObject(JsonNode input, String field) {
        JsonNode value = input.get(field);
        if (value == null || value.isNull()) return null;
        if (!value.isObject()) throw new IllegalArgumentException(field + " must be a JSON object");
        return value;
    }

    private List<UUID> requiredUuidList(JsonNode input, String field) {
        JsonNode values = input.get(field);
        if (values == null || !values.isArray() || values.isEmpty() || values.size() > 200)
            throw new IllegalArgumentException(field + " must contain 1 to 200 UUID values");
        return java.util.stream.StreamSupport.stream(values.spliterator(), false)
            .map(value -> {
                if (!value.isTextual()) throw new IllegalArgumentException(field + " entries must be UUID strings");
                try { return UUID.fromString(value.asText()); }
                catch (IllegalArgumentException exception) {
                    throw new IllegalArgumentException(field + " entries must be UUID strings", exception);
                }
            }).toList();
    }
}
