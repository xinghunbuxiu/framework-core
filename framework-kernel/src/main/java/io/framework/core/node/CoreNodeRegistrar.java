package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.observability.DatabaseDiagnosticsService;
import io.framework.core.observability.RuntimeEventRepository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 通过受保护的 Gate 边界暴露平台注册表管理能力。 每个 Handler 在 Gate 精确 Action 授权之后再次校验平台管理员身份， 避免其他角色的授权授予平台管理权。 Handler
 * 入参经 record 的 {@code treeToValue} 映射，禁止离散字段名字面量读取。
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

    public CoreNodeRegistrar(
            GateRegistry gate,
            NodeAvailability availability,
            NodeService nodes,
            NodeTypeService nodeTypes,
            NodeAttrService attributes,
            AppRegistryService apps,
            RuntimeEventRepository runtimeEvents,
            DatabaseDiagnosticsService databaseDiagnostics,
            PlatformAdministratorGuard administrators,
            ObjectMapper mapper) {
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
            throw new IllegalStateException(
                    "Platform root Node must be active before Core administration Gate registration");

        List<NodeManifest.Entry> entries =
                List.of(
                        entry(
                                NODE_CREATE,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["typeId","ownerNodeId","parentNodeId","name"],
                 "properties":{
                   "typeId":{"type":"string","format":"uuid"},
                   "ownerNodeId":{"type":"string","format":"uuid"},
                   "parentNodeId":{"type":"string","format":"uuid"},
                   "name":{"type":"string","minLength":1,"maxLength":200},
                   "description":{"type":["string","null"]},
                   "attributes":{"type":"object"}}}
                """,
                                nodeViewSchema()),
                        entry(NODE_GET, uuidInput("id"), nodeViewSchema()),
                        entry(
                                NODE_UPDATE,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["id","name","expectedRevision"],
                 "properties":{"id":{"type":"string","format":"uuid"},
                   "name":{"type":"string","minLength":1,"maxLength":200},
                   "description":{"type":["string","null"]},
                   "expectedRevision":{"type":"integer","minimum":1}}}
                """,
                                nodeViewSchema()),
                        entry(NODE_ACTIVATE, transitionInput("id"), nodeViewSchema()),
                        entry(NODE_ARCHIVE, transitionInput("id"), nodeViewSchema()),
                        entry(NODE_DELETE, transitionInput("id"), flagSchema("deleted")),
                        entry(
                                NODE_LIST,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["page","size"],
                 "properties":{"parentId":{"type":"string","format":"uuid"},
                   "typeId":{"type":"string","format":"uuid"},
                   "status":{"type":"string","enum":["PENDING","ACTIVE","ARCHIVED","DELETED"]},
                   "page":{"type":"integer","minimum":0},
                   "size":{"type":"integer","minimum":1,"maximum":200}}}
                """,
                                nodePageSchema()),
                        entry(
                                APP_REGISTER,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["appCode","appName","instanceName","identityName"],
                 "properties":{
                   "appCode":{"type":"string","minLength":3,"maxLength":128,
                     "pattern":"^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$"},
                   "appName":{"type":"string","minLength":1,"maxLength":200},
                   "instanceName":{"type":"string","minLength":1,"maxLength":200},
                   "identityName":{"type":"string","minLength":1,"maxLength":200},
                   "description":{"type":["string","null"],"maxLength":1000}}}
                """,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["appNodeId","instanceNodeId","identityNodeId","appCode","appName","instanceName","identityName","relationIds"],
                 "properties":{"appNodeId":{"type":"string","format":"uuid"},
                   "instanceNodeId":{"type":"string","format":"uuid"},
                   "identityNodeId":{"type":"string","format":"uuid"},
                   "appCode":{"type":"string"},
                   "appName":{"type":"string"},"instanceName":{"type":"string"},"identityName":{"type":"string"},
                   "relationIds":{"type":"array","minItems":3,"maxItems":3,"items":{"type":"string","format":"uuid"}}}}
                """),
                        entry(
                                APP_LIST,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["page","size"],
                 "properties":{"page":{"type":"integer","minimum":0},"size":{"type":"integer","minimum":1,"maximum":200}}}
                """,
                                nodePageSchema()),
                        entry(
                                RUNTIME_EVENT_LIST,
                                """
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
                """,
                                runtimeEventPageSchema()),
                        entry(
                                DATABASE_DIAGNOSTICS,
                                """
                {"type":"object","additionalProperties":false}
                """,
                                databaseDiagnosticsSchema()),
                        entry(
                                TYPE_CREATE,
                                """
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
                """,
                                nodeTypeViewSchema()),
                        entry(TYPE_GET, uuidInput("id"), nodeTypeViewSchema()),
                        entry(
                                TYPE_UPDATE,
                                """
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
                """,
                                nodeTypeViewSchema()),
                        entry(TYPE_RETIRE, transitionInput("id"), flagSchema("retired")),
                        entry(
                                TYPE_LIST,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["page","size"],
                 "properties":{"namespace":{"type":"string","minLength":1},
                   "status":{"type":"string","enum":["ACTIVE","RETIRED"]},
                   "page":{"type":"integer","minimum":0},
                   "size":{"type":"integer","minimum":1,"maximum":200}}}
                """,
                                nodeTypePageSchema()),
                        entry(ATTR_GET, uuidInput("nodeId"), nodeAttrViewSchema()),
                        entry(
                                ATTR_REPLACE,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["nodeId","attributes","expectedVersion"],
                 "properties":{"nodeId":{"type":"string","format":"uuid"},
                   "attributes":{"type":"object"},
                   "expectedVersion":{"type":"integer","minimum":1}}}
                """,
                                nodeAttrViewSchema()),
                        entry(
                                ATTR_PATCH,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["nodeId","patch","expectedVersion"],
                 "properties":{"nodeId":{"type":"string","format":"uuid"},
                   "patch":{"type":"object"},
                   "expectedVersion":{"type":"integer","minimum":1}}}
                """,
                                nodeAttrViewSchema()),
                        entry(
                                ATTR_CLEAR,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["nodeId","expectedVersion"],
                 "properties":{"nodeId":{"type":"string","format":"uuid"},
                   "expectedVersion":{"type":"integer","minimum":1}}}
                """,
                                nodeAttrViewSchema()),
                        entry(
                                ATTR_BATCH_GET,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["nodeIds"],
                 "properties":{"nodeIds":{"type":"array","minItems":1,"maxItems":200,
                   "items":{"type":"string","format":"uuid"}}}}
                """,
                                nodeAttrBatchSchema()));

        Map<String, NodeHandler> handlers =
                Map.ofEntries(
                        Map.entry(
                                NODE_CREATE,
                                admin(
                                        (input, context) ->
                                                mapper.valueToTree(
                                                        nodes.create(
                                                                read(
                                                                        input,
                                                                        NodeDtos.CreateRequest
                                                                                .class))))),
                        Map.entry(
                                NODE_GET,
                                admin(
                                        (input, context) -> {
                                            IdRequest request = read(input, IdRequest.class);
                                            return mapper.valueToTree(nodes.get(request.id()));
                                        })),
                        Map.entry(
                                NODE_UPDATE,
                                admin(
                                        (input, context) -> {
                                            NodeUpdateInput request =
                                                    read(input, NodeUpdateInput.class);
                                            return mapper.valueToTree(
                                                    nodes.update(
                                                            request.id(),
                                                            new NodeDtos.UpdateRequest(
                                                                    request.name(),
                                                                    request.description(),
                                                                    request.expectedRevision())));
                                        })),
                        Map.entry(
                                NODE_ACTIVATE,
                                admin(
                                        (input, context) -> {
                                            IdRevisionRequest request =
                                                    read(input, IdRevisionRequest.class);
                                            return mapper.valueToTree(
                                                    nodes.activatePending(
                                                            request.id(),
                                                            request.expectedRevision()));
                                        })),
                        Map.entry(
                                NODE_ARCHIVE,
                                admin(
                                        (input, context) -> {
                                            IdRevisionRequest request =
                                                    read(input, IdRevisionRequest.class);
                                            return mapper.valueToTree(
                                                    nodes.archive(
                                                            request.id(),
                                                            request.expectedRevision()));
                                        })),
                        Map.entry(
                                NODE_DELETE,
                                admin(
                                        (input, context) -> {
                                            IdRevisionRequest request =
                                                    read(input, IdRevisionRequest.class);
                                            nodes.delete(request.id(), request.expectedRevision());
                                            return mapper.valueToTree(new NodeDeleteResponse(true));
                                        })),
                        Map.entry(
                                NODE_LIST,
                                admin(
                                        (input, context) -> {
                                            NodeListRequest request =
                                                    read(input, NodeListRequest.class);
                                            return mapper.valueToTree(
                                                    nodes.list(
                                                            request.parentId(),
                                                            request.typeId(),
                                                            request.status(),
                                                            request.page(),
                                                            request.size()));
                                        })),
                        Map.entry(
                                APP_REGISTER,
                                admin(
                                        (input, context) -> {
                                            AppRegisterRequest request =
                                                    read(input, AppRegisterRequest.class);
                                            return mapper.valueToTree(
                                                    apps.register(
                                                            request.appCode(),
                                                            request.appName(),
                                                            request.instanceName(),
                                                            request.identityName(),
                                                            request.description()));
                                        })),
                        Map.entry(
                                APP_LIST,
                                admin(
                                        (input, context) -> {
                                            PageRequest request = read(input, PageRequest.class);
                                            return mapper.valueToTree(
                                                    apps.list(request.page(), request.size()));
                                        })),
                        Map.entry(
                                RUNTIME_EVENT_LIST,
                                admin(
                                        (input, context) -> {
                                            RuntimeEventListRequest request =
                                                    read(input, RuntimeEventListRequest.class);
                                            return mapper.valueToTree(
                                                    runtimeEvents.findAll(
                                                            request.toFilter(),
                                                            request.page(),
                                                            request.size()));
                                        })),
                        Map.entry(
                                DATABASE_DIAGNOSTICS,
                                admin(
                                        (input, context) ->
                                                mapper.valueToTree(databaseDiagnostics.inspect()))),
                        Map.entry(
                                TYPE_CREATE,
                                admin(
                                        (input, context) -> {
                                            NodeTypeCreateInput request =
                                                    read(input, NodeTypeCreateInput.class);
                                            return mapper.valueToTree(
                                                    nodeTypes.create(
                                                            new NodeTypeDtos.CreateRequest(
                                                                    request.namespace(),
                                                                    request.code(),
                                                                    request.name(),
                                                                    PlatformBootstrap
                                                                            .PLATFORM_NODE_ID,
                                                                    request.attributesSchema(),
                                                                    request.relationRules(),
                                                                    request.lifecycleRules(),
                                                                    request.parentRules(),
                                                                    request.description())));
                                        })),
                        Map.entry(
                                TYPE_GET,
                                admin(
                                        (input, context) -> {
                                            IdRequest request = read(input, IdRequest.class);
                                            return mapper.valueToTree(nodeTypes.get(request.id()));
                                        })),
                        Map.entry(
                                TYPE_UPDATE,
                                admin(
                                        (input, context) -> {
                                            NodeTypeUpdateInput request =
                                                    read(input, NodeTypeUpdateInput.class);
                                            return mapper.valueToTree(
                                                    nodeTypes.update(
                                                            request.id(),
                                                            new NodeTypeDtos.UpdateRequest(
                                                                    request.name(),
                                                                    request.attributesSchema(),
                                                                    request.relationRules(),
                                                                    request.lifecycleRules(),
                                                                    request.parentRules(),
                                                                    request.description(),
                                                                    request.expectedRevision())));
                                        })),
                        Map.entry(
                                TYPE_RETIRE,
                                admin(
                                        (input, context) -> {
                                            IdRevisionRequest request =
                                                    read(input, IdRevisionRequest.class);
                                            nodeTypes.retire(
                                                    request.id(), request.expectedRevision());
                                            return mapper.valueToTree(
                                                    new NodeTypeRetireResponse(true));
                                        })),
                        Map.entry(
                                TYPE_LIST,
                                admin(
                                        (input, context) -> {
                                            NodeTypeListRequest request =
                                                    read(input, NodeTypeListRequest.class);
                                            return mapper.valueToTree(
                                                    nodeTypes.list(
                                                            request.namespace(),
                                                            request.status(),
                                                            request.page(),
                                                            request.size()));
                                        })),
                        Map.entry(
                                ATTR_GET,
                                admin(
                                        (input, context) -> {
                                            NodeIdRequest request =
                                                    read(input, NodeIdRequest.class);
                                            return mapper.valueToTree(
                                                    attributes.get(request.nodeId()));
                                        })),
                        Map.entry(
                                ATTR_REPLACE,
                                admin(
                                        (input, context) -> {
                                            AttrReplaceInput request =
                                                    read(input, AttrReplaceInput.class);
                                            return mapper.valueToTree(
                                                    attributes.replace(
                                                            request.nodeId(),
                                                            new NodeAttrDtos.ReplaceRequest(
                                                                    request.attributes(),
                                                                    request.expectedVersion())));
                                        })),
                        Map.entry(
                                ATTR_PATCH,
                                admin(
                                        (input, context) -> {
                                            AttrPatchInput request =
                                                    read(input, AttrPatchInput.class);
                                            return mapper.valueToTree(
                                                    attributes.patch(
                                                            request.nodeId(),
                                                            new NodeAttrDtos.PatchRequest(
                                                                    request.patch(),
                                                                    request.expectedVersion())));
                                        })),
                        Map.entry(
                                ATTR_CLEAR,
                                admin(
                                        (input, context) -> {
                                            AttrClearInput request =
                                                    read(input, AttrClearInput.class);
                                            return mapper.valueToTree(
                                                    attributes.clear(
                                                            request.nodeId(),
                                                            request.expectedVersion()));
                                        })),
                        Map.entry(
                                ATTR_BATCH_GET,
                                admin(
                                        (input, context) -> {
                                            NodeAttrDtos.BatchGetRequest request =
                                                    read(input, NodeAttrDtos.BatchGetRequest.class);
                                            return mapper.valueToTree(
                                                    attributes.batchGet(request.nodeIds()));
                                        })));

        gate.register(
                new NodeManifest("1", PlatformBootstrap.PLATFORM_NODE_ID, "SYS/PLATFORM", entries),
                handlers);
    }

    public static List<String> administrativeActionIds() {
        return List.of(
                NODE_CREATE,
                NODE_GET,
                NODE_UPDATE,
                NODE_ACTIVATE,
                NODE_ARCHIVE,
                NODE_DELETE,
                NODE_LIST,
                APP_REGISTER,
                APP_LIST,
                RUNTIME_EVENT_LIST,
                DATABASE_DIAGNOSTICS,
                TYPE_CREATE,
                TYPE_GET,
                TYPE_UPDATE,
                TYPE_RETIRE,
                TYPE_LIST,
                ATTR_GET,
                ATTR_REPLACE,
                ATTR_PATCH,
                ATTR_CLEAR,
                ATTR_BATCH_GET);
    }

    private NodeHandler admin(NodeHandler operation) {
        return (input, context) -> {
            administrators.requireHumanAdministrator(context);
            return operation.handle(input, context);
        };
    }

    private NodeManifest.Entry entry(String action, String inputSchema, String outputSchema) {
        return new NodeManifest.Entry(
                action,
                NodeManifest.Exposure.EXTERNAL,
                NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                schema(inputSchema),
                schema(outputSchema));
    }

    private String uuidInput(String field) {
        return """
            {"type":"object","additionalProperties":false,"required":["%s"],
             "properties":{"%s":{"type":"string","format":"uuid"}}}
            """
                .formatted(field, field);
    }

    private String transitionInput(String field) {
        return """
            {"type":"object","additionalProperties":false,"required":["%s","expectedRevision"],
             "properties":{"%s":{"type":"string","format":"uuid"},
               "expectedRevision":{"type":"integer","minimum":1}}}
            """
                .formatted(field, field);
    }

    private JsonNode schema(String value) {
        try {
            return mapper.readTree(value);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Invalid built-in Core administration Manifest schema", exception);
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
            """
                .formatted(nodeViewSchema());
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
                       "installedAt":{"type":["string","null"]},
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
            """
                .formatted(nodeTypeViewSchema());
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
            """
                .formatted(nodeAttrViewSchema());
    }

    private String flagSchema(String field) {
        return """
            {"type":"object","additionalProperties":false,"required":["%s"],
             "properties":{"%s":{"type":"boolean"}}}
            """
                .formatted(field, field);
    }

    /** 将 Gate 入参 JsonNode 映射为强类型 record。 */
    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record IdRequest(UUID id) {}

    private record IdRevisionRequest(UUID id, long expectedRevision) {}

    private record NodeIdRequest(UUID nodeId) {}

    private record NodeUpdateInput(
            UUID id, String name, String description, Long expectedRevision) {}

    private record NodeListRequest(UUID parentId, UUID typeId, String status, int page, int size) {}

    private record AppRegisterRequest(
            String appCode,
            String appName,
            String instanceName,
            String identityName,
            String description) {}

    private record PageRequest(int page, int size) {}

    /** 运行时事件分页查询入参。 */
    private record RuntimeEventListRequest(
            UUID correlationId,
            String eventType,
            String severity,
            String outcome,
            OffsetDateTime occurredFrom,
            OffsetDateTime occurredUntil,
            int page,
            int size) {
        RuntimeEventRepository.EventFilter toFilter() {
            return new RuntimeEventRepository.EventFilter(
                    correlationId, eventType, severity, outcome, occurredFrom, occurredUntil);
        }
    }

    /** Gate 入参：创建 NodeType（registeredBy 由平台常量注入）。 */
    private record NodeTypeCreateInput(
            String namespace,
            String code,
            String name,
            JsonNode attributesSchema,
            JsonNode relationRules,
            JsonNode lifecycleRules,
            JsonNode parentRules,
            String description) {}

    private record NodeTypeUpdateInput(
            UUID id,
            String name,
            JsonNode attributesSchema,
            JsonNode relationRules,
            JsonNode lifecycleRules,
            JsonNode parentRules,
            String description,
            Long expectedRevision) {}

    private record NodeTypeListRequest(String namespace, String status, int page, int size) {}

    private record AttrReplaceInput(UUID nodeId, JsonNode attributes, Long expectedVersion) {}

    private record AttrPatchInput(UUID nodeId, JsonNode patch, Long expectedVersion) {}

    private record AttrClearInput(UUID nodeId, long expectedVersion) {}

    private record NodeDeleteResponse(boolean deleted) {}

    private record NodeTypeRetireResponse(boolean retired) {}
}
