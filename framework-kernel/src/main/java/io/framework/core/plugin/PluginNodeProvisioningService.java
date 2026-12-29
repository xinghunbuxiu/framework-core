package io.framework.core.plugin;

import static org.jooq.impl.DSL.concat;
import static org.jooq.impl.DSL.inline;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.api.plugin.PluginManifest;
import io.framework.core.jooq.Tables;
import io.framework.core.node.NodeSchemaValidator;
import io.framework.core.node.NodeTypeStatus;
import io.framework.core.node.PlatformBootstrap;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Persists the stable identity of a plugin-contributed Node. This service provisions metadata only;
 * it does not activate runtime handlers.
 */
@Service
public class PluginNodeProvisioningService {
    private final DSLContext dsl;
    private final ObjectMapper mapper;
    private final NodeSchemaValidator schemas;

    public PluginNodeProvisioningService(
            DSLContext dsl, ObjectMapper mapper, NodeSchemaValidator schemas) {
        this.dsl = dsl;
        this.mapper = mapper;
        this.schemas = schemas;
    }

    @Transactional
    public void ensureContributionTypes(
            String pluginId,
            java.util.List<PluginManifest.NodeContributionDescriptor> contributions) {
        for (var contribution : contributions) {
            validateIdentity(pluginId, contribution);
            String[] parts = contribution.nodeType().split("/", 2);
            var type = Tables.FW_NODE_TYPE;
            // An installed JAR may provide richer schemas in its migrations. Never overwrite them.
            dsl.insertInto(type)
                    .columns(
                            type.ID,
                            type.NAMESPACE,
                            type.CODE,
                            type.NAME,
                            type.REGISTERED_BY_NODE_ID,
                            type.ATTRIBUTES_SCHEMA,
                            type.RELATION_RULES)
                    .values(
                            UUID.nameUUIDFromBytes(
                                    ("plugin-type:" + contribution.nodeType())
                                            .getBytes(StandardCharsets.UTF_8)),
                            parts[0],
                            parts[1],
                            parts[1],
                            PlatformBootstrap.PLATFORM_NODE_ID,
                            JSONB.valueOf("{\"type\":\"object\",\"additionalProperties\":false}"),
                            JSONB.valueOf("{\"schemaVersion\":2,\"outgoing\":[]}"))
                    .onConflict(type.NAMESPACE, type.CODE)
                    .doNothing()
                    .execute();
        }
    }

    @Transactional
    public ProvisionedNode provision(
            String pluginId, PluginManifest.NodeContributionDescriptor contribution) {
        return provisionInternal(pluginId, contribution);
    }

    @Transactional
    public java.util.List<ProvisionedNode> provisionAll(
            String pluginId,
            java.util.List<PluginManifest.NodeContributionDescriptor> contributions) {
        if (contributions == null || contributions.isEmpty())
            throw new IllegalArgumentException("At least one Node contribution is required");
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (var contribution : contributions) {
            if (contribution == null || !keys.add(contribution.contributionKey()))
                throw new IllegalArgumentException(
                        "Node contributions must have unique non-null keys");
        }
        return contributions.stream()
                .map(contribution -> provisionInternal(pluginId, contribution))
                .toList();
    }

    @Transactional(readOnly = true)
    public java.util.List<BoundNode> findBoundNodes(String pluginId) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");
        var b = Tables.FW_PLUGIN_NODE_BINDING.as("b");
        var n = Tables.FW_NODE.as("n");
        var nt = Tables.FW_NODE_TYPE.as("nt");
        var nodeType = concat(nt.NAMESPACE, inline("/"), nt.CODE).as("node_type");
        return dsl.select(b.CONTRIBUTION_KEY, n.ID, nodeType, n.STATUS)
                .from(b)
                .join(n)
                .on(n.ID.eq(b.NODE_ID))
                .join(nt)
                .on(nt.ID.eq(b.NODE_TYPE_ID))
                .where(b.PLUGIN_ID.eq(pluginId).and(b.STATUS.eq(PluginBindingStatus.BOUND.code())))
                .orderBy(b.CONTRIBUTION_KEY)
                .fetch(
                        row ->
                                new BoundNode(
                                        row.get(b.CONTRIBUTION_KEY),
                                        row.get(n.ID),
                                        row.get(nodeType),
                                        row.get(n.STATUS)));
    }

    private ProvisionedNode provisionInternal(
            String pluginId, PluginManifest.NodeContributionDescriptor contribution) {
        validateIdentity(pluginId, contribution);
        String[] typeParts = contribution.nodeType().split("/", 2);
        String namespace = typeParts[0];
        String typeCode = typeParts[1];

        var type =
                dsl.select(Tables.FW_NODE_TYPE.ID, Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA)
                        .from(Tables.FW_NODE_TYPE)
                        .where(
                                Tables.FW_NODE_TYPE
                                        .NAMESPACE
                                        .eq(namespace)
                                        .and(Tables.FW_NODE_TYPE.CODE.eq(typeCode))
                                        .and(
                                                Tables.FW_NODE_TYPE.STATUS.eq(
                                                        NodeTypeStatus.ACTIVE.code())))
                        .forShare()
                        .fetchOne();
        if (type == null)
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Plugin NodeType is not registered and active: " + contribution.nodeType());

        UUID typeId = type.get(Tables.FW_NODE_TYPE.ID);
        var attributesSchema = readJson(type.get(Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA));
        schemas.validate(attributesSchema, mapper.createObjectNode());

        UUID nodeId = stableNodeId(pluginId, contribution.contributionKey());
        UUID platformNodeId = PlatformBootstrap.PLATFORM_NODE_ID;

        dsl.insertInto(Tables.FW_PLUGIN_NODE_BINDING)
                .columns(
                        Tables.FW_PLUGIN_NODE_BINDING.PLUGIN_ID,
                        Tables.FW_PLUGIN_NODE_BINDING.CONTRIBUTION_KEY,
                        Tables.FW_PLUGIN_NODE_BINDING.NODE_ID,
                        Tables.FW_PLUGIN_NODE_BINDING.NODE_TYPE_ID,
                        Tables.FW_PLUGIN_NODE_BINDING.STATUS)
                .values(
                        pluginId,
                        contribution.contributionKey(),
                        nodeId,
                        typeId,
                        PluginBindingStatus.BOUND.code())
                .onConflict(
                        Tables.FW_PLUGIN_NODE_BINDING.PLUGIN_ID,
                        Tables.FW_PLUGIN_NODE_BINDING.CONTRIBUTION_KEY)
                .doNothing()
                .execute();

        var binding =
                dsl.select(
                                Tables.FW_PLUGIN_NODE_BINDING.NODE_ID,
                                Tables.FW_PLUGIN_NODE_BINDING.NODE_TYPE_ID,
                                Tables.FW_PLUGIN_NODE_BINDING.STATUS)
                        .from(Tables.FW_PLUGIN_NODE_BINDING)
                        .where(
                                Tables.FW_PLUGIN_NODE_BINDING
                                        .PLUGIN_ID
                                        .eq(pluginId)
                                        .and(
                                                Tables.FW_PLUGIN_NODE_BINDING.CONTRIBUTION_KEY.eq(
                                                        contribution.contributionKey())))
                        .forUpdate()
                        .fetchOne();
        if (binding == null)
            throw new IllegalStateException("Plugin Node binding disappeared during provisioning");

        UUID boundNodeId = binding.get(Tables.FW_PLUGIN_NODE_BINDING.NODE_ID);
        UUID boundTypeId = binding.get(Tables.FW_PLUGIN_NODE_BINDING.NODE_TYPE_ID);
        String bindingStatus = binding.get(Tables.FW_PLUGIN_NODE_BINDING.STATUS);
        if (!nodeId.equals(boundNodeId) || !typeId.equals(boundTypeId))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Plugin Node identity or NodeType changed; an explicit migration is required");
        if (PluginBindingStatus.RELEASED.matches(bindingStatus)) {
            int rebound =
                    dsl.update(Tables.FW_PLUGIN_NODE_BINDING)
                            .set(
                                    Tables.FW_PLUGIN_NODE_BINDING.STATUS,
                                    PluginBindingStatus.BOUND.code())
                            .where(
                                    Tables.FW_PLUGIN_NODE_BINDING
                                            .PLUGIN_ID
                                            .eq(pluginId)
                                            .and(
                                                    Tables.FW_PLUGIN_NODE_BINDING.CONTRIBUTION_KEY
                                                            .eq(contribution.contributionKey()))
                                            .and(
                                                    Tables.FW_PLUGIN_NODE_BINDING.STATUS.eq(
                                                            PluginBindingStatus.RELEASED.code())))
                            .execute();
            if (rebound != 1)
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Released plugin Node binding changed concurrently");
        } else if (!PluginBindingStatus.BOUND.matches(bindingStatus)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Plugin Node binding cannot be provisioned from status " + bindingStatus);
        }

        var node =
                dsl.select(
                                Tables.FW_NODE.ID,
                                Tables.FW_NODE.TYPE_ID,
                                Tables.FW_NODE.STATUS,
                                Tables.FW_NODE.OWNER_NODE_ID,
                                Tables.FW_NODE.PARENT_NODE_ID)
                        .from(Tables.FW_NODE)
                        .where(Tables.FW_NODE.ID.eq(nodeId))
                        .forUpdate()
                        .fetchOne();
        if (node == null) {
            dsl.insertInto(Tables.FW_NODE)
                    .columns(
                            Tables.FW_NODE.ID,
                            Tables.FW_NODE.TYPE_ID,
                            Tables.FW_NODE.NAME,
                            Tables.FW_NODE.STATUS,
                            Tables.FW_NODE.OWNER_NODE_ID,
                            Tables.FW_NODE.PARENT_NODE_ID,
                            Tables.FW_NODE.DESCRIPTION)
                    .values(
                            nodeId,
                            typeId,
                            contribution.contributionKey(),
                            NodeStatus.PENDING.code(),
                            platformNodeId,
                            platformNodeId,
                            "Node contributed by plugin " + pluginId)
                    .execute();
            dsl.insertInto(Tables.FW_NODE_ATTR)
                    .columns(Tables.FW_NODE_ATTR.NODE_ID, Tables.FW_NODE_ATTR.ATTRIBUTES)
                    .values(nodeId, JSONB.valueOf("{}"))
                    .execute();
            return new ProvisionedNode(
                    pluginId,
                    contribution.contributionKey(),
                    nodeId,
                    typeId,
                    NodeStatus.PENDING.code());
        }

        String nodeStatus = node.get(Tables.FW_NODE.STATUS);
        if (!typeId.equals(node.get(Tables.FW_NODE.TYPE_ID))
                || !platformNodeId.equals(node.get(Tables.FW_NODE.OWNER_NODE_ID))
                || !platformNodeId.equals(node.get(Tables.FW_NODE.PARENT_NODE_ID))) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Stable plugin Node ID is occupied by a different Node");
        }
        if (NodeStatus.TOMBSTONED.matches(nodeStatus))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Tombstoned plugin Node cannot be provisioned again");
        if (NodeStatus.ARCHIVED.matches(nodeStatus)) {
            int restored =
                    dsl.update(Tables.FW_NODE)
                            .set(Tables.FW_NODE.STATUS, NodeStatus.PENDING.code())
                            .set(Tables.FW_NODE.ARCHIVED_FROM_STATUS, (String) null)
                            .set(Tables.FW_NODE.ARCHIVED_AT, (java.time.OffsetDateTime) null)
                            .set(Tables.FW_NODE.REVISION, Tables.FW_NODE.REVISION.plus(1))
                            .set(
                                    Tables.FW_NODE.UPDATED_AT,
                                    org.jooq.impl.DSL.currentOffsetDateTime())
                            .where(
                                    Tables.FW_NODE
                                            .ID
                                            .eq(nodeId)
                                            .and(
                                                    Tables.FW_NODE.STATUS.eq(
                                                            NodeStatus.ARCHIVED.code())))
                            .execute();
            if (restored != 1)
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Archived plugin Node changed concurrently");
            return new ProvisionedNode(
                    pluginId,
                    contribution.contributionKey(),
                    nodeId,
                    typeId,
                    NodeStatus.PENDING.code());
        }
        return new ProvisionedNode(
                pluginId, contribution.contributionKey(), nodeId, typeId, nodeStatus);
    }

    private void validateIdentity(
            String pluginId, PluginManifest.NodeContributionDescriptor contribution) {
        if (pluginId == null || !pluginId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pluginId");
        if (contribution == null
                || contribution.contributionKey() == null
                || !contribution.contributionKey().matches("^[a-z][a-z0-9-]{0,79}$"))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid Node contribution identity");
        if (contribution.nodeType() == null || !contribution.nodeType().contains("/"))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid contributed NodeType");
        String namespace = contribution.nodeType().split("/", 2)[0];
        if (!namespace.equals("APP." + pluginId))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Plugin may contribute Nodes only to its own APP namespace");
    }

    private UUID stableNodeId(String pluginId, String contributionKey) {
        String identity = "framework-plugin-node:" + pluginId + ":" + contributionKey;
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    private com.fasterxml.jackson.databind.JsonNode readJson(Object value) {
        try {
            return mapper.readTree(value.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Invalid NodeType schema stored in database", e);
        }
    }

    public record ProvisionedNode(
            String pluginId, String contributionKey, UUID nodeId, UUID nodeTypeId, String status) {}

    public record BoundNode(String contributionKey, UUID nodeId, String nodeType, String status) {}
}
