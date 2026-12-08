package io.framework.core.plugin;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.PluginManifest;
import io.framework.core.node.NodeSchemaValidator;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Persists the stable identity of a plugin-contributed Node.
 * This service provisions metadata only; it does not activate runtime handlers.
 */
@Service
public class PluginNodeProvisioningService {
    private static final UUID PLATFORM_NODE_ID =
        UUID.fromString("00000000-0000-4000-8000-000000000002");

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
        return dsl.fetch("""
            SELECT b.contribution_key, n.id AS node_id,
                   nt.namespace || '/' || nt.code AS node_type, n.status
            FROM fw_plugin_node_binding b
            JOIN fw_node n ON n.id=b.node_id
            JOIN fw_node_type nt ON nt.id=b.node_type_id
            WHERE b.plugin_id=? AND b.status='BOUND'
            ORDER BY b.contribution_key
            """, pluginId).map(row -> new BoundNode(
                row.get("contribution_key", String.class),
                row.get("node_id", UUID.class),
                row.get("node_type", String.class),
                row.get("status", String.class)));
    }

    private ProvisionedNode provisionInternal(String pluginId,
                                               PluginManifest.NodeContributionDescriptor contribution) {
        validateIdentity(pluginId, contribution);
        String[] typeParts = contribution.nodeType().split("/", 2);
        String namespace = typeParts[0];
        String typeCode = typeParts[1];

        var type = dsl.fetchOne("""
            SELECT id, attributes_schema
            FROM fw_node_type
            WHERE namespace=? AND code=? AND status='ACTIVE'
            FOR SHARE
            """, namespace, typeCode);
        if (type == null)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Plugin NodeType is not registered and active: " + contribution.nodeType());

        UUID typeId = type.get("id", UUID.class);
        var attributesSchema = readJson(type.get("attributes_schema"));
        schemas.validate(attributesSchema, mapper.createObjectNode());

        UUID nodeId = stableNodeId(pluginId, contribution.contributionKey());

        dsl.execute("""
            INSERT INTO fw_plugin_node_binding
              (plugin_id, contribution_key, node_id, node_type_id, status)
            VALUES (?, ?, ?, ?, 'BOUND')
            ON CONFLICT (plugin_id, contribution_key) DO NOTHING
            """, pluginId, contribution.contributionKey(), nodeId, typeId);

        var binding = dsl.fetchOne("""
            SELECT node_id, node_type_id, status
            FROM fw_plugin_node_binding
            WHERE plugin_id=? AND contribution_key=?
            FOR UPDATE
            """, pluginId, contribution.contributionKey());
        if (binding == null)
            throw new IllegalStateException("Plugin Node binding disappeared during provisioning");

        UUID boundNodeId = binding.get("node_id", UUID.class);
        UUID boundTypeId = binding.get("node_type_id", UUID.class);
        String bindingStatus = binding.get("status", String.class);
        if (!"BOUND".equals(bindingStatus))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Released plugin Node binding cannot be provisioned again");
        if (!nodeId.equals(boundNodeId) || !typeId.equals(boundTypeId))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Plugin Node identity or NodeType changed; an explicit migration is required");

        var node = dsl.fetchOne("""
            SELECT id, type_id, status, owner_node_id, parent_node_id
            FROM fw_node WHERE id=?
            """, nodeId);
        if (node == null) {
            dsl.execute("""
                INSERT INTO fw_node
                  (id, type_id, name, status, owner_node_id, parent_node_id, description)
                VALUES (?, ?, ?, 'PENDING', ?, ?, ?)
                """, nodeId, typeId, contribution.contributionKey(),
                PLATFORM_NODE_ID, PLATFORM_NODE_ID,
                "Node contributed by plugin " + pluginId);
            dsl.execute("""
                INSERT INTO fw_node_attr(node_id, attributes)
                VALUES (?, '{}'::jsonb)
                """, nodeId);
            return new ProvisionedNode(pluginId, contribution.contributionKey(),
                nodeId, typeId, "PENDING");
        }

        String nodeStatus = node.get("status", String.class);
        if (!typeId.equals(node.get("type_id", UUID.class))
            || !PLATFORM_NODE_ID.equals(node.get("owner_node_id", UUID.class))
            || !PLATFORM_NODE_ID.equals(node.get("parent_node_id", UUID.class))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Stable plugin Node ID is occupied by a different Node");
        }
        if ("ARCHIVED".equals(nodeStatus) || "TOMBSTONED".equals(nodeStatus))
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
