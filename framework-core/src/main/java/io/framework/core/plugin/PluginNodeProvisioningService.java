package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.PluginManifest;
import io.framework.core.node.NodeSchemaValidator;
import io.framework.core.node.NodeStatus;
import io.framework.core.node.NodeTypeStatus;
import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static io.framework.core.plugin.PluginTables.BINDING;
import static io.framework.core.plugin.PluginTables.BINDING_CONTRIBUTION_KEY;
import static io.framework.core.plugin.PluginTables.BINDING_NODE_ID;
import static io.framework.core.plugin.PluginTables.BINDING_NODE_TYPE_ID;
import static io.framework.core.plugin.PluginTables.BINDING_PLUGIN_ID;
import static io.framework.core.plugin.PluginTables.BINDING_STATUS;
import static io.framework.core.plugin.PluginTables.NODE;
import static io.framework.core.plugin.PluginTables.NODE_ATTR;
import static io.framework.core.plugin.PluginTables.NODE_ATTR_ATTRIBUTES;
import static io.framework.core.plugin.PluginTables.NODE_ATTR_NODE_ID;
import static io.framework.core.plugin.PluginTables.NODE_DESCRIPTION;
import static io.framework.core.plugin.PluginTables.NODE_ID;
import static io.framework.core.plugin.PluginTables.NODE_NAME;
import static io.framework.core.plugin.PluginTables.NODE_OWNER_NODE_ID;
import static io.framework.core.plugin.PluginTables.NODE_PARENT_NODE_ID;
import static io.framework.core.plugin.PluginTables.NODE_STATUS;
import static io.framework.core.plugin.PluginTables.NODE_TYPE;
import static io.framework.core.plugin.PluginTables.NODE_TYPE_ATTRIBUTES_SCHEMA;
import static io.framework.core.plugin.PluginTables.NODE_TYPE_CODE;
import static io.framework.core.plugin.PluginTables.NODE_TYPE_ID;
import static io.framework.core.plugin.PluginTables.NODE_TYPE_NAMESPACE;
import static io.framework.core.plugin.PluginTables.NODE_TYPE_PK;
import static io.framework.core.plugin.PluginTables.NODE_TYPE_STATUS;
import static org.jooq.impl.DSL.concat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;

/**
 * Persists the stable identity of a plugin-contributed Node.
 * This service provisions metadata only; it does not activate runtime handlers.
 */
@Service
public class PluginNodeProvisioningService {
    private final DSLContext dsl;
    private final ObjectMapper mapper;
    private final NodeSchemaValidator schemas;

    public PluginNodeProvisioningService(DSLContext dsl, ObjectMapper mapper,
                                         NodeSchemaValidator schemas) {
        this.dsl = dsl;
        this.mapper = mapper;
        this.schemas = schemas;
    }

    @Transactional
    public ProvisionedNode provision(String pluginId,
                                     PluginManifest.NodeContributionDescriptor contribution) {
        return provisionInternal(pluginId, contribution);
    }

    @Transactional
    public java.util.List<ProvisionedNode> provisionAll(
        String pluginId, java.util.List<PluginManifest.NodeContributionDescriptor> contributions) {
        if (contributions == null || contributions.isEmpty())
            throw new IllegalArgumentException("At least one Node contribution is required");
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (var contribution : contributions) {
            if (contribution == null || !keys.add(contribution.contributionKey()))
                throw new IllegalArgumentException("Node contributions must have unique non-null keys");
        }
        return contributions.stream().map(contribution -> provisionInternal(pluginId, contribution)).toList();
    }

    @Transactional(readOnly = true)
    public java.util.List<BoundNode> findBoundNodes(String pluginId) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");
        Table<Record> b = BINDING.as("b");
        Table<Record> n = NODE.as("n");
        Table<Record> nt = NODE_TYPE.as("nt");
        var contributionKey = field(name("b", "contribution_key"), String.class);
        var nodeId = field(name("n", "id"), UUID.class);
        var nodeStatus = field(name("n", "status"), String.class);
        var nodeType = concat(
            field(name("nt", "namespace"), String.class),
            inline("/"),
            field(name("nt", "code"), String.class)).as("node_type");
        return dsl.select(contributionKey, nodeId.as("node_id"), nodeType, nodeStatus)
            .from(b)
            .join(n).on(nodeId.eq(field(name("b", "node_id"), UUID.class)))
            .join(nt).on(field(name("nt", "id"), UUID.class)
                .eq(field(name("b", "node_type_id"), UUID.class)))
            .where(field(name("b", "plugin_id"), String.class).eq(pluginId)
                .and(field(name("b", "status"), String.class).eq(PluginBindingStatus.BOUND.code())))
            .orderBy(contributionKey)
            .fetch(row -> new BoundNode(
                row.get(contributionKey),
                row.get("node_id", UUID.class),
                row.get("node_type", String.class),
                row.get(nodeStatus)));
    }

    private ProvisionedNode provisionInternal(String pluginId,
                                               PluginManifest.NodeContributionDescriptor contribution) {
        validateIdentity(pluginId, contribution);
        String[] typeParts = contribution.nodeType().split("/", 2);
        String namespace = typeParts[0];
        String typeCode = typeParts[1];

        var type = dsl.select(NODE_TYPE_PK, NODE_TYPE_ATTRIBUTES_SCHEMA)
            .from(NODE_TYPE)
            .where(NODE_TYPE_NAMESPACE.eq(namespace)
                .and(NODE_TYPE_CODE.eq(typeCode))
                .and(NODE_TYPE_STATUS.eq(NodeTypeStatus.ACTIVE.code())))
            .forShare()
            .fetchOne();
        if (type == null)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Plugin NodeType is not registered and active: " + contribution.nodeType());

        UUID typeId = type.get(NODE_TYPE_PK);
        var attributesSchema = readJson(type.get(NODE_TYPE_ATTRIBUTES_SCHEMA));
        schemas.validate(attributesSchema, mapper.createObjectNode());

        UUID nodeId = stableNodeId(pluginId, contribution.contributionKey());
        UUID platformNodeId = PlatformBootstrap.PLATFORM_NODE_ID;

        dsl.insertInto(BINDING)
            .columns(BINDING_PLUGIN_ID, BINDING_CONTRIBUTION_KEY, BINDING_NODE_ID,
                BINDING_NODE_TYPE_ID, BINDING_STATUS)
            .values(pluginId, contribution.contributionKey(), nodeId, typeId,
                PluginBindingStatus.BOUND.code())
            .onConflict(BINDING_PLUGIN_ID, BINDING_CONTRIBUTION_KEY)
            .doNothing()
            .execute();

        var binding = dsl.select(BINDING_NODE_ID, BINDING_NODE_TYPE_ID, BINDING_STATUS)
            .from(BINDING)
            .where(BINDING_PLUGIN_ID.eq(pluginId)
                .and(BINDING_CONTRIBUTION_KEY.eq(contribution.contributionKey())))
            .forUpdate()
            .fetchOne();
        if (binding == null)
            throw new IllegalStateException("Plugin Node binding disappeared during provisioning");

        UUID boundNodeId = binding.get(BINDING_NODE_ID);
        UUID boundTypeId = binding.get(BINDING_NODE_TYPE_ID);
        String bindingStatus = binding.get(BINDING_STATUS);
        if (!PluginBindingStatus.BOUND.matches(bindingStatus))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Released plugin Node binding cannot be provisioned again");
        if (!nodeId.equals(boundNodeId) || !typeId.equals(boundTypeId))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Plugin Node identity or NodeType changed; an explicit migration is required");

        var node = dsl.select(NODE_ID, NODE_TYPE_ID, NODE_STATUS, NODE_OWNER_NODE_ID, NODE_PARENT_NODE_ID)
            .from(NODE)
            .where(NODE_ID.eq(nodeId))
            .fetchOne();
        if (node == null) {
            dsl.insertInto(NODE)
                .columns(NODE_ID, NODE_TYPE_ID, NODE_NAME, NODE_STATUS,
                    NODE_OWNER_NODE_ID, NODE_PARENT_NODE_ID, NODE_DESCRIPTION)
                .values(nodeId, typeId, contribution.contributionKey(), NodeStatus.PENDING.code(),
                    platformNodeId, platformNodeId,
                    "Node contributed by plugin " + pluginId)
                .execute();
            dsl.insertInto(NODE_ATTR)
                .columns(NODE_ATTR_NODE_ID, NODE_ATTR_ATTRIBUTES)
                .values(nodeId, JSONB.valueOf("{}"))
                .execute();
            return new ProvisionedNode(pluginId, contribution.contributionKey(),
                nodeId, typeId, NodeStatus.PENDING.code());
        }

        String nodeStatus = node.get(NODE_STATUS);
        if (!typeId.equals(node.get(NODE_TYPE_ID))
            || !platformNodeId.equals(node.get(NODE_OWNER_NODE_ID))
            || !platformNodeId.equals(node.get(NODE_PARENT_NODE_ID))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Stable plugin Node ID is occupied by a different Node");
        }
        if (NodeStatus.ARCHIVED.matches(nodeStatus) || NodeStatus.TOMBSTONED.matches(nodeStatus))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Archived or tombstoned plugin Node cannot be provisioned again");
        return new ProvisionedNode(pluginId, contribution.contributionKey(),
            nodeId, typeId, nodeStatus);
    }

    private void validateIdentity(String pluginId,
                                  PluginManifest.NodeContributionDescriptor contribution) {
        if (pluginId == null || !pluginId.matches(
            "^[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pluginId");
        if (contribution == null || contribution.contributionKey() == null
            || !contribution.contributionKey().matches("^[a-z][a-z0-9-]{0,79}$"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Node contribution identity");
        if (contribution.nodeType() == null || !contribution.nodeType().contains("/"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid contributed NodeType");
        String namespace = contribution.nodeType().split("/", 2)[0];
        if (!namespace.equals("APP." + pluginId))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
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

    public record ProvisionedNode(String pluginId, String contributionKey,
                                  UUID nodeId, UUID nodeTypeId, String status) {}

    public record BoundNode(String contributionKey, UUID nodeId, String nodeType, String status) {}
}
