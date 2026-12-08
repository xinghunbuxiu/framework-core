package io.framework.core.plugin;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Owns lifecycle transitions for Nodes bound to a plugin installation.
 * A transition is applied to the complete bound Node set in one transaction.
 */
@Service
public class PluginNodeLifecycleService {
    private final DSLContext dsl;

    public PluginNodeLifecycleService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public void activatePending(String pluginId, Collection<UUID> nodeIds) {
        transitionBoundNodes(pluginId, nodeIds, "PENDING", "ACTIVE");
    }

    @Transactional
    public void enableDisabled(String pluginId, Collection<UUID> nodeIds) {
        transitionBoundNodes(pluginId, nodeIds, "DISABLED", "ACTIVE");
    }

    @Transactional
    public void disableActive(String pluginId, Collection<UUID> nodeIds) {
        transitionBoundNodes(pluginId, nodeIds, "ACTIVE", "DISABLED");
    }

    /**
     * Archives all Nodes owned by a plugin and releases their stable bindings.
     * No Node row is deleted; the installation audit record remains untouched.
     */
    /**
     * Idempotently ensures the complete bound Node set is disabled.
     * ACTIVE Nodes are transitioned; already DISABLED Nodes remain unchanged.
     */
    @Transactional
    public void ensureDisabled(String pluginId, Collection<UUID> requestedNodeIds) {
        validateRequestedSet(pluginId, requestedNodeIds);
        List<Record> boundNodes = lockBoundNodes(pluginId);
        assertCompleteSet(requestedNodeIds, boundNodes);
        for (Record node : boundNodes) {
            String status = node.get("status", String.class);
            if (!Set.of("ACTIVE", "DISABLED").contains(status))
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node must be ACTIVE or DISABLED but is " + status);
        }
        for (Record node : boundNodes) {
            if (!"ACTIVE".equals(node.get("status", String.class))) continue;
            UUID nodeId = node.get("id", UUID.class);
            long revision = node.get("revision", Long.class);
            int updated = dsl.execute("""
                UPDATE fw_node SET status='DISABLED', revision=revision+1,
                    updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND status='ACTIVE' AND revision=?
                """, nodeId, revision);
            if (updated != 1)
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node lifecycle changed concurrently: " + nodeId);
        }
    }

    private void validateRequestedSet(String pluginId, Collection<UUID> requestedNodeIds) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");
        if (requestedNodeIds == null || requestedNodeIds.isEmpty()
            || requestedNodeIds.stream().anyMatch(java.util.Objects::isNull))
            throw new IllegalArgumentException("A non-empty Node ID set is required");
        if (new HashSet<>(requestedNodeIds).size() != requestedNodeIds.size())
            throw new IllegalArgumentException("Duplicate Node IDs are not allowed");
    }

    private List<Record> lockBoundNodes(String pluginId) {
        return dsl.fetch("""
            SELECT n.id, n.status, n.revision
            FROM fw_plugin_node_binding b
            JOIN fw_node n ON n.id=b.node_id
            WHERE b.plugin_id=? AND b.status='BOUND'
            ORDER BY n.id
            FOR UPDATE OF n
            """, pluginId);
    }

    private void assertCompleteSet(Collection<UUID> requestedNodeIds, List<Record> boundNodes) {
        Set<UUID> requested = new HashSet<>(requestedNodeIds);
        Set<UUID> boundIds = boundNodes.stream()
            .map(row -> row.get("id", UUID.class))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (!boundIds.equals(requested))
            throw new PluginNodeLifecycleConflictException(
                "Requested Node set does not match the plugin's complete bound Node set");
    }

    @Transactional
    public void archiveBoundNodes(String pluginId) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");

        List<Record> nodes = dsl.fetch("""
            SELECT n.id, n.status, n.revision
            FROM fw_plugin_node_binding b
            JOIN fw_node n ON n.id=b.node_id
            WHERE b.plugin_id=? AND b.status='BOUND'
            ORDER BY n.id
            FOR UPDATE OF b, n
            """, pluginId);
        if (nodes.isEmpty()) return;

        boolean hasExternalDependents = dsl.fetch("""
            SELECT dependent.id
            FROM fw_node dependent
            WHERE dependent.status IN ('PENDING','ACTIVE','SUSPENDED','DISABLED')
              AND dependent.id NOT IN (
                  SELECT node_id FROM fw_plugin_node_binding
                  WHERE plugin_id=? AND status='BOUND'
              )
              AND (
                  dependent.parent_node_id IN (
                      SELECT node_id FROM fw_plugin_node_binding
                      WHERE plugin_id=? AND status='BOUND'
                  )
                  OR dependent.owner_node_id IN (
                      SELECT node_id FROM fw_plugin_node_binding
                      WHERE plugin_id=? AND status='BOUND'
                  )
              )
            LIMIT 1
            """, pluginId, pluginId, pluginId).isNotEmpty();
        if (hasExternalDependents)
            throw new PluginNodeLifecycleConflictException(
                "Plugin Nodes have live dependents; archive dependent Nodes first");

        for (Record node : nodes) {
            UUID nodeId = node.get("id", UUID.class);
            String status = node.get("status", String.class);
            long revision = node.get("revision", Long.class);
            if (!Set.of("PENDING", "ACTIVE", "SUSPENDED", "DISABLED").contains(status))
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node cannot be archived from state " + status + ": " + nodeId);
            int updated = dsl.execute("""
                UPDATE fw_node
                SET status='ARCHIVED', archived_from_status=?, archived_at=CURRENT_TIMESTAMP,
                    revision=revision+1, updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND status=? AND revision=?
                """, status, nodeId, status, revision);
            if (updated != 1)
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node changed concurrently during archive: " + nodeId);
        }

        int released = dsl.execute("""
            UPDATE fw_plugin_node_binding
            SET status='RELEASED', revision=revision+1, updated_at=CURRENT_TIMESTAMP
            WHERE plugin_id=? AND status='BOUND'
            """, pluginId);
        if (released != nodes.size())
            throw new PluginNodeLifecycleConflictException(
                "Plugin Node bindings changed concurrently during archive");
    }

    private void transitionBoundNodes(String pluginId, Collection<UUID> requestedNodeIds,
                                      String expectedStatus, String targetStatus) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");
        if (requestedNodeIds == null || requestedNodeIds.isEmpty()
            || requestedNodeIds.stream().anyMatch(java.util.Objects::isNull))
            throw new IllegalArgumentException("A non-empty Node ID set is required");
        Set<UUID> requested = new HashSet<>(requestedNodeIds);
        if (requested.size() != requestedNodeIds.size())
            throw new IllegalArgumentException("Duplicate Node IDs are not allowed");

        List<Record> boundNodes = dsl.fetch("""
            SELECT n.id, n.status, n.revision
            FROM fw_plugin_node_binding b
            JOIN fw_node n ON n.id=b.node_id
            WHERE b.plugin_id=? AND b.status='BOUND'
            ORDER BY n.id
            FOR UPDATE OF n
            """, pluginId);

        Set<UUID> boundIds = boundNodes.stream()
            .map(row -> row.get("id", UUID.class))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (!boundIds.equals(requested))
            throw new PluginNodeLifecycleConflictException(
                "Requested Node set does not match the plugin's complete bound Node set");

        for (Record node : boundNodes) {
            String currentStatus = node.get("status", String.class);
            if (!expectedStatus.equals(currentStatus))
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node " + node.get("id", UUID.class) + " must be " + expectedStatus
                        + " but is " + currentStatus);
        }

        for (Record node : boundNodes) {
            UUID nodeId = node.get("id", UUID.class);
            long revision = node.get("revision", Long.class);
            int updated = dsl.execute("""
                UPDATE fw_node
                SET status=?, revision=revision+1, updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND status=? AND revision=?
                """, targetStatus, nodeId, expectedStatus, revision);
            if (updated != 1)
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node lifecycle changed concurrently: " + nodeId);
        }
    }

    public static class PluginNodeLifecycleConflictException extends RuntimeException {
        public PluginNodeLifecycleConflictException(String message) {
            super(message);
        }
    }
}
