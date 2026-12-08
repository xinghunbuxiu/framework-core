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
