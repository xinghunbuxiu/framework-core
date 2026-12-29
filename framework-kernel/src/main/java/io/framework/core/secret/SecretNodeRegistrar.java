package io.framework.core.secret;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.NodeCodes;
import io.framework.core.node.PlatformBootstrap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 通过预留的 {@code SYS/SECRET} Gate Node 暴露密钥中心管理能力。 Handler 永不返回明文材料。 */
@Component
public final class SecretNodeRegistrar {
    private final GateRegistry gate;
    private final SecretCenterService secrets;
    private final PlatformAdministratorGuard administrators;
    private final ObjectMapper mapper;

    public SecretNodeRegistrar(
            GateRegistry gate,
            SecretCenterService secrets,
            PlatformAdministratorGuard administrators,
            ObjectMapper mapper) {
        this.gate = gate;
        this.secrets = secrets;
        this.administrators = administrators;
        this.mapper = mapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void register() {
        List<NodeManifest.Entry> entries =
                List.of(
                        entry(
                                NodeCodes.SECRET_REF_REGISTER,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["secretRef","usageType","provider","providerRef"],
                 "properties":{
                   "secretRef":{"type":"string","minLength":8,"maxLength":200},
                   "usageType":{"type":"string","enum":["INTEGRATION","WEBHOOK","JWT","PAYMENT","DEVICE","OTHER"]},
                   "provider":{"type":"string","enum":["MANAGED","ENV"]},
                   "providerRef":{"type":"string","minLength":1,"maxLength":500},
                   "ownerAppCode":{"type":"string","minLength":1,"maxLength":200},
                   "remark":{"type":"string","maxLength":1000}}}
                """,
                                refSchema()),
                        entry(
                                NodeCodes.SECRET_REF_LIST,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["limit"],
                 "properties":{
                   "limit":{"type":"integer","minimum":1,"maximum":200},
                   "usageType":{"type":"string"},
                   "ownerAppCode":{"type":"string","minLength":1,"maxLength":200}}}
                """,
                                pageSchema()),
                        entry(
                                NodeCodes.SECRET_REF_GET,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["secretRef"],
                 "properties":{"secretRef":{"type":"string","minLength":8,"maxLength":200}}}
                """,
                                refSchema()),
                        entry(
                                NodeCodes.SECRET_MATERIAL_PUT,
                                """
                {"type":"object","additionalProperties":false,
                 "required":["secretRef","plaintext"],
                 "properties":{
                   "secretRef":{"type":"string","minLength":8,"maxLength":200},
                   "plaintext":{"type":"string","minLength":1,"maxLength":65536}}}
                """,
                                refSchema()),
                        entry(
                                NodeCodes.SECRET_MATERIAL_REENCRYPT,
                                """
                {"type":"object","additionalProperties":false,"properties":{}}
                """,
                                reencryptSchema()),
                        entry(
                                NodeCodes.SECRET_KEY_RING_STATUS,
                                """
                {"type":"object","additionalProperties":false,"properties":{}}
                """,
                                keyRingStatusSchema()));

        Map<String, NodeHandler> handlers = new HashMap<>();
        handlers.put(
                NodeCodes.SECRET_REF_REGISTER,
                admin(
                        (input, context) -> {
                            RegisterRequest request = read(input, RegisterRequest.class);
                            return mapper.valueToTree(
                                    secrets.register(
                                            request.secretRef(),
                                            request.usageType(),
                                            request.provider(),
                                            request.providerRef(),
                                            request.ownerAppCode(),
                                            request.remark(),
                                            context));
                        }));
        handlers.put(
                NodeCodes.SECRET_REF_LIST,
                admin(
                        (input, context) -> {
                            ListRequest request = read(input, ListRequest.class);
                            return mapper.valueToTree(
                                    secrets.list(
                                            request.usageType(),
                                            request.ownerAppCode(),
                                            request.limit(),
                                            context));
                        }));
        handlers.put(
                NodeCodes.SECRET_REF_GET,
                admin(
                        (input, context) -> {
                            GetRequest request = read(input, GetRequest.class);
                            return mapper.valueToTree(secrets.get(request.secretRef(), context));
                        }));
        handlers.put(
                NodeCodes.SECRET_MATERIAL_PUT,
                admin(
                        (input, context) -> {
                            PutMaterialRequest request = read(input, PutMaterialRequest.class);
                            return mapper.valueToTree(
                                    secrets.putMaterial(
                                            request.secretRef(), request.plaintext(), context));
                        }));
        handlers.put(
                NodeCodes.SECRET_MATERIAL_REENCRYPT,
                admin(
                        (input, context) ->
                                mapper.valueToTree(secrets.reencryptToActiveKey(context))));
        handlers.put(
                NodeCodes.SECRET_KEY_RING_STATUS,
                admin((input, context) -> mapper.valueToTree(secrets.keyRingStatus(context))));

        gate.register(
                new NodeManifest(
                        "1",
                        PlatformBootstrap.SECRET_NODE_ID,
                        NodeCodes.SECRET_NODE_TYPE_PATH,
                        entries),
                handlers);
    }

    public static List<String> administrativeActionIds() {
        return NodeCodes.secretAdministrationActionIds();
    }

    private NodeHandler admin(NodeHandler operation) {
        return (input, context) -> {
            administrators.requireHumanAdministrator(context);
            return operation.handle(input, context);
        };
    }

    private NodeManifest.Entry entry(String action, String inputSchema, JsonNode outputSchema) {
        return new NodeManifest.Entry(
                action,
                NodeManifest.Exposure.EXTERNAL,
                NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                schema(inputSchema),
                outputSchema);
    }

    private JsonNode refSchema() {
        return schema(
                """
            {"type":"object","additionalProperties":false,
             "required":["secretRef","refKind","usageType","provider","providerRef","ownerAppCode",
                         "status","remark","revision","hasMaterial","createdAt","updatedAt"],
             "properties":{
               "secretRef":{"type":"string"},
               "refKind":{"type":"string","enum":["SECRET","CERTIFICATE"]},
               "usageType":{"type":"string"},
               "provider":{"type":"string","enum":["MANAGED","ENV"]},
               "providerRef":{"type":["string","null"]},
               "ownerAppCode":{"type":["string","null"]},
               "status":{"type":"string","enum":["ACTIVE","DISABLED"]},
               "remark":{"type":["string","null"]},
               "revision":{"type":"integer","minimum":1},
               "hasMaterial":{"type":"boolean"},
               "createdAt":{"type":"string","format":"date-time"},
               "updatedAt":{"type":"string","format":"date-time"}}}
            """);
    }

    private JsonNode pageSchema() {
        JsonNode page =
                schema(
                        """
            {"type":"object","additionalProperties":false,
             "required":["items"],
             "properties":{"items":{"type":"array"}}}
            """);
        ((com.fasterxml.jackson.databind.node.ObjectNode) page.path("properties").path("items"))
                .set("items", refSchema());
        return page;
    }

    private JsonNode reencryptSchema() {
        return schema(
                """
            {"type":"object","additionalProperties":false,
             "required":["activeKeyVersion","knownKeyVersions","scanned","alreadyActive","reencrypted","failed"],
             "properties":{
               "activeKeyVersion":{"type":"string"},
               "knownKeyVersions":{"type":"array","items":{"type":"string"}},
               "scanned":{"type":"integer","minimum":0},
               "alreadyActive":{"type":"integer","minimum":0},
               "reencrypted":{"type":"integer","minimum":0},
               "failed":{"type":"integer","minimum":0}}}
            """);
    }

    private JsonNode keyRingStatusSchema() {
        return schema(
                """
            {"type":"object","additionalProperties":false,
             "required":["activeKeyVersion","knownKeyVersions","materialsPendingReencrypt"],
             "properties":{
               "activeKeyVersion":{"type":"string"},
               "knownKeyVersions":{"type":"array","items":{"type":"string"}},
               "materialsPendingReencrypt":{"type":"integer","minimum":0}}}
            """);
    }

    private JsonNode schema(String value) {
        try {
            return mapper.readTree(value);
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Invalid Secret administration Manifest schema", exception);
        }
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record RegisterRequest(
            String secretRef,
            String usageType,
            String provider,
            String providerRef,
            String ownerAppCode,
            String remark) {}

    private record ListRequest(String usageType, String ownerAppCode, int limit) {}

    private record GetRequest(String secretRef) {}

    private record PutMaterialRequest(String secretRef, String plaintext) {}
}
