package io.framework.core.node;

import static io.framework.core.jooq.Tables.FW_NODE_RELATION;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.api.security.FrameworkBuiltInServices;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Atomically provisions the Framework-owned identity graph for one external App. The caller must
 * pass the HUMAN administrator check at the Gate boundary.
 */
@Service
public class AppRegistryService {
    private static final Pattern APP_CODE =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private final NodeService nodes;
    private final NodeRepository nodeRepository;
    private final NodeAttrRepository attributes;
    private final NodeRelationService relations;
    private final ObjectMapper mapper;
    private final org.jooq.DSLContext dsl;

    public AppRegistryService(
            NodeService nodes,
            NodeRepository nodeRepository,
            NodeAttrRepository attributes,
            NodeRelationService relations,
            ObjectMapper mapper,
            org.jooq.DSLContext dsl) {
        this.nodes = nodes;
        this.nodeRepository = nodeRepository;
        this.attributes = attributes;
        this.relations = relations;
        this.mapper = mapper;
        this.dsl = dsl;
    }

    @Transactional
    public RegistrationView register(
            String appCode,
            String appName,
            String instanceName,
            String identityName,
            String description) {
        String code = requireAppCode(appCode);
        String resolvedAppName = requireName(appName, "appName");
        String resolvedInstanceName = requireName(instanceName, "instanceName");
        String resolvedIdentityName = requireName(identityName, "identityName");
        if (description != null && description.length() > 1000)
            throw new IllegalArgumentException("description must not exceed 1000 characters");

        UUID platformId = PlatformBootstrap.PLATFORM_NODE_ID;
        JsonNode appAttrs =
                mapper.createObjectNode()
                        .put(AppAttributes.APP_CODE, code)
                        .put(AppAttributes.KIND, AppKind.BUSINESS.code());
        NodeDtos.NodeView app =
                createActiveNode(
                        PlatformBootstrap.APP_TYPE_ID,
                        platformId,
                        platformId,
                        resolvedAppName,
                        description,
                        appAttrs);
        NodeDtos.NodeView instance =
                createActiveNode(
                        PlatformBootstrap.APP_INSTANCE_TYPE_ID,
                        app.id(),
                        app.id(),
                        resolvedInstanceName,
                        "Runtime instance of " + resolvedAppName,
                        null);
        NodeDtos.NodeView identity =
                createActiveNode(
                        PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                        app.id(),
                        app.id(),
                        resolvedIdentityName,
                        "Service identity for " + resolvedAppName,
                        null);

        var empty = mapper.createObjectNode();
        NodeRelationDtos.RelationView appIdentity =
                relations.createSystem(
                        new NodeRelationDtos.CreateRequest(
                                app.id(),
                                "SYS.APP_SERVICE_IDENTITY",
                                identity.id(),
                                platformId,
                                null,
                                null,
                                empty.deepCopy()));
        NodeRelationDtos.RelationView instanceApp =
                relations.createSystem(
                        new NodeRelationDtos.CreateRequest(
                                instance.id(),
                                "SYS.INSTANCE_OF_APP",
                                app.id(),
                                platformId,
                                null,
                                null,
                                empty.deepCopy()));
        NodeRelationDtos.RelationView instanceIdentity =
                relations.createSystem(
                        new NodeRelationDtos.CreateRequest(
                                instance.id(),
                                "SYS.INSTANCE_USES_IDENTITY",
                                identity.id(),
                                platformId,
                                null,
                                null,
                                empty.deepCopy()));

        return new RegistrationView(
                app.id(),
                instance.id(),
                identity.id(),
                code,
                app.name(),
                instance.name(),
                identity.name(),
                List.of(appIdentity.id(), instanceApp.id(), instanceIdentity.id()));
    }

    @Transactional(readOnly = true)
    public NodeDtos.PageView list(int page, int size) {
        if (page < 0 || size < 1 || size > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        return nodeRepository.listBusinessApps(page, size);
    }

    /** 创建或核对 Framework MCP 的稳定平台身份。历史关系被撤销时失败关闭， 禁止重启过程悄悄恢复运维人员已经撤销的身份链。 */
    @Transactional
    public RegistrationView ensureFrameworkMcpService() {
        JsonNode appAttributes =
                mapper.createObjectNode()
                        .put(AppAttributes.APP_CODE, FrameworkBuiltInServices.MCP_APP_CODE)
                        .put(AppAttributes.KIND, AppKind.PLATFORM_SERVICE.code());
        NodeDtos.NodeView app =
                ensurePlatformNode(
                        FrameworkBuiltInServices.MCP_APP_NODE_ID,
                        PlatformBootstrap.APP_TYPE_ID,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        "Framework MCP",
                        "Framework built-in MCP transport service",
                        appAttributes);
        NodeDtos.NodeView instance =
                ensurePlatformNode(
                        FrameworkBuiltInServices.MCP_INSTANCE_NODE_ID,
                        PlatformBootstrap.APP_INSTANCE_TYPE_ID,
                        app.id(),
                        app.id(),
                        "Framework MCP Runtime",
                        "Framework MCP deployment instance",
                        null);
        NodeDtos.NodeView identity =
                ensurePlatformNode(
                        FrameworkBuiltInServices.MCP_SERVICE_IDENTITY_NODE_ID,
                        PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                        app.id(),
                        app.id(),
                        "Framework MCP Service",
                        "Framework MCP machine identity",
                        null);

        var empty = mapper.createObjectNode();
        UUID appIdentity =
                ensureSystemRelation(
                        app.id(), NodeCodes.SYS_APP_SERVICE_IDENTITY, identity.id(), empty);
        UUID instanceApp =
                ensureSystemRelation(instance.id(), NodeCodes.SYS_INSTANCE_OF_APP, app.id(), empty);
        UUID instanceIdentity =
                ensureSystemRelation(
                        instance.id(), NodeCodes.SYS_INSTANCE_USES_IDENTITY, identity.id(), empty);
        return new RegistrationView(
                app.id(),
                instance.id(),
                identity.id(),
                FrameworkBuiltInServices.MCP_APP_CODE,
                app.name(),
                instance.name(),
                identity.name(),
                List.of(appIdentity, instanceApp, instanceIdentity));
    }

    private NodeDtos.NodeView ensurePlatformNode(
            UUID id,
            UUID typeId,
            UUID ownerId,
            UUID parentId,
            String name,
            String description,
            JsonNode initialAttributes) {
        var existing = nodeRepository.find(id);
        if (existing.isEmpty()) {
            NodeDtos.NodeView created =
                    nodes.createPlatformManaged(
                            id,
                            new NodeDtos.CreateRequest(
                                    typeId,
                                    ownerId,
                                    parentId,
                                    name,
                                    description,
                                    initialAttributes));
            return nodes.activatePending(created.id(), created.revision());
        }
        NodeDtos.NodeView node = existing.get();
        if (!typeId.equals(node.typeId())
                || !ownerId.equals(node.ownerNodeId())
                || !parentId.equals(node.parentNodeId())
                || !name.equals(node.name())
                || !NodeStatus.ACTIVE.matches(node.status())) {
            throw new IllegalStateException(
                    "Framework MCP reserved Node conflicts with existing identity: " + id);
        }
        if (initialAttributes != null) {
            JsonNode stored =
                    attributes.find(id).map(NodeAttrDtos.NodeAttrView::attributes).orElse(null);
            if (!initialAttributes.equals(stored))
                throw new IllegalStateException(
                        "Framework MCP reserved APP attributes conflict with baseline");
        }
        return node;
    }

    private UUID ensureSystemRelation(
            UUID sourceId, String relationType, UUID targetId, JsonNode relationAttributes) {
        var rows =
                dsl.select(FW_NODE_RELATION.ID, FW_NODE_RELATION.STATUS)
                        .from(FW_NODE_RELATION)
                        .where(
                                FW_NODE_RELATION
                                        .SOURCE_NODE_ID
                                        .eq(sourceId)
                                        .and(FW_NODE_RELATION.RELATION_TYPE.eq(relationType))
                                        .and(FW_NODE_RELATION.TARGET_NODE_ID.eq(targetId))
                                        .and(
                                                FW_NODE_RELATION.DECLARED_BY_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID)))
                        .orderBy(FW_NODE_RELATION.CREATED_AT.desc())
                        .fetch();
        if (!rows.isEmpty()) {
            var active =
                    rows.stream()
                            .filter(
                                    row ->
                                            NodeRelationStatus.ACTIVE.matches(
                                                    row.get(FW_NODE_RELATION.STATUS)))
                            .toList();
            if (active.size() == 1) return active.get(0).get(FW_NODE_RELATION.ID);
            throw new IllegalStateException(
                    "Framework MCP reserved relation is not uniquely active: " + relationType);
        }
        return relations
                .createSystem(
                        new NodeRelationDtos.CreateRequest(
                                sourceId,
                                relationType,
                                targetId,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                null,
                                null,
                                relationAttributes.deepCopy()))
                .id();
    }

    private NodeDtos.NodeView createActiveNode(
            UUID typeId,
            UUID ownerId,
            UUID parentId,
            String name,
            String description,
            JsonNode attributes) {
        NodeDtos.NodeView created =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                typeId, ownerId, parentId, name, description, attributes));
        return nodes.activatePending(created.id(), created.revision());
    }

    private static String requireName(String value, String field) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(field + " must contain 1 to 200 characters");
        String normalized = value.trim();
        if (normalized.length() > 200)
            throw new IllegalArgumentException(field + " must contain 1 to 200 characters");
        return normalized;
    }

    private static String requireAppCode(String appCode) {
        if (appCode == null || appCode.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "appCode is required");
        String code = appCode.trim();
        if (code.length() < 3 || code.length() > 128 || !APP_CODE.matcher(code).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "appCode format is invalid");
        return code;
    }

    public record RegistrationView(
            UUID appNodeId,
            UUID instanceNodeId,
            UUID identityNodeId,
            String appCode,
            String appName,
            String instanceName,
            String identityName,
            List<UUID> relationIds) {
        public RegistrationView {
            relationIds = List.copyOf(relationIds);
        }
    }
}
