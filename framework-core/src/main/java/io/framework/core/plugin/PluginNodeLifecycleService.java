package io.framework.core.plugin;

import io.framework.core.jooq.Tables;
import io.framework.core.node.NodeStatus;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;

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
        transitionBoundNodes(pluginId, nodeIds, NodeStatus.PENDING.code(), NodeStatus.ACTIVE.code());
    }

    @Transactional
    public void enableDisabled(String pluginId, Collection<UUID> nodeIds) {
        transitionBoundNodes(pluginId, nodeIds, NodeStatus.DISABLED.code(), NodeStatus.ACTIVE.code());
    }

    @Transactional
    public void disableActive(String pluginId, Collection<UUID> nodeIds) {
        transitionBoundNodes(pluginId, nodeIds, NodeStatus.ACTIVE.code(), NodeStatus.DISABLED.code());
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
        Set<String> allowed = Set.of(NodeStatus.ACTIVE.code(), NodeStatus.DISABLED.code());
        for (Record node : boundNodes) {
            String status = node.get(Tables.FW_NODE.STATUS);
            if (!allowed.contains(status))
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node must be ACTIVE or DISABLED but is " + status);
        }
        for (Record node : boundNodes) {
            if (!NodeStatus.ACTIVE.matches(node.get(Tables.FW_NODE.STATUS))) continue;
            UUID nodeId = node.get(Tables.FW_NODE.ID);
            long revision = node.get(Tables.FW_NODE.REVISION);
            int updated = dsl.update(Tables.FW_NODE)
                .set(Tables.FW_NODE.STATUS, NodeStatus.DISABLED.code())
                .set(Tables.FW_NODE.REVISION, Tables.FW_NODE.REVISION.plus(1))
                .set(Tables.FW_NODE.UPDATED_AT, currentOffsetDateTime())
                .where(Tables.FW_NODE.ID.eq(nodeId)
                    .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code()))
                    .and(Tables.FW_NODE.REVISION.eq(revision)))
                .execute();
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
        var b = Tables.FW_PLUGIN_NODE_BINDING.as("b");
        var n = Tables.FW_NODE.as("n");
        var nId = field(name("n", "id"), UUID.class);
        var nStatus = field(name("n", "status"), String.class);
        var nRevision = field(name("n", "revision"), Long.class);
        return dsl.select(nId.as("id"), nStatus.as("status"), nRevision.as("revision"))
            .from(b)
            .join(n).on(nId.eq(field(name("b", "node_id"), UUID.class)))
            .where(field(name("b", "plugin_id"), String.class).eq(pluginId)
                .and(field(name("b", "status"), String.class).eq(PluginBindingStatus.BOUND.code())))
            .orderBy(nId)
            .forUpdate().of(n)
            .fetch()
            .map(r -> (Record) r);
    }

    private void assertCompleteSet(Collection<UUID> requestedNodeIds, List<Record> boundNodes) {
        Set<UUID> requested = new HashSet<>(requestedNodeIds);
        Set<UUID> boundIds = boundNodes.stream()
            .map(row -> row.get(Tables.FW_NODE.ID))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (!boundIds.equals(requested))
            throw new PluginNodeLifecycleConflictException(
                "Requested Node set does not match the plugin's complete bound Node set");
    }

    @Transactional
    public void archiveBoundNodes(String pluginId) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");

        var b = Tables.FW_PLUGIN_NODE_BINDING.as("b");
        var n = Tables.FW_NODE.as("n");
        var nId = field(name("n", "id"), UUID.class);
        var nStatus = field(name("n", "status"), String.class);
        var nRevision = field(name("n", "revision"), Long.class);
        List<Record> nodes = dsl.select(nId.as("id"), nStatus.as("status"), nRevision.as("revision"))
            .from(b)
            .join(n).on(nId.eq(field(name("b", "node_id"), UUID.class)))
            .where(field(name("b", "plugin_id"), String.class).eq(pluginId)
                .and(field(name("b", "status"), String.class).eq(PluginBindingStatus.BOUND.code())))
            .orderBy(nId)
            .forUpdate().of(b, n)
            .fetch()
            .map(r -> (Record) r);
        if (nodes.isEmpty()) return;

        var boundNodeIds = select(Tables.FW_PLUGIN_NODE_BINDING.NODE_ID)
            .from(Tables.FW_PLUGIN_NODE_BINDING)
            .where(Tables.FW_PLUGIN_NODE_BINDING.PLUGIN_ID.eq(pluginId)
                .and(Tables.FW_PLUGIN_NODE_BINDING.STATUS.eq(PluginBindingStatus.BOUND.code())));

        var dependent = Tables.FW_NODE.as("dependent");
        var dependentId = field(name("dependent", "id"), UUID.class);
        var dependentStatus = field(name("dependent", "status"), String.class);
        var dependentParent = field(name("dependent", "parent_node_id"), UUID.class);
        var dependentOwner = field(name("dependent", "owner_node_id"), UUID.class);
        boolean hasExternalDependents = dsl.fetchExists(selectOne()
            .from(dependent)
            .where(dependentStatus.in(Arrays.asList(NodeStatus.archivableDependentCodes()))
                .and(dependentId.notIn(boundNodeIds))
                .and(dependentParent.in(boundNodeIds).or(dependentOwner.in(boundNodeIds)))));
        if (hasExternalDependents)
            throw new PluginNodeLifecycleConflictException(
                "Plugin Nodes have live dependents; archive dependent Nodes first");

        Set<String> archivable = Set.copyOf(Arrays.asList(NodeStatus.archivableSourceCodes()));
        for (Record node : nodes) {
            UUID nodeId = node.get(Tables.FW_NODE.ID);
            String status = node.get(Tables.FW_NODE.STATUS);
            long revision = node.get(Tables.FW_NODE.REVISION);
            if (!archivable.contains(status))
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node cannot be archived from state " + status + ": " + nodeId);
            int updated = dsl.update(Tables.FW_NODE)
                .set(Tables.FW_NODE.STATUS, NodeStatus.ARCHIVED.code())
                .set(Tables.FW_NODE.ARCHIVED_FROM_STATUS, status)
                .set(Tables.FW_NODE.ARCHIVED_AT, currentOffsetDateTime())
                .set(Tables.FW_NODE.REVISION, Tables.FW_NODE.REVISION.plus(1))
                .set(Tables.FW_NODE.UPDATED_AT, currentOffsetDateTime())
                .where(Tables.FW_NODE.ID.eq(nodeId)
                    .and(Tables.FW_NODE.STATUS.eq(status))
                    .and(Tables.FW_NODE.REVISION.eq(revision)))
                .execute();
            if (updated != 1)
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node changed concurrently during archive: " + nodeId);
        }

        int released = dsl.update(Tables.FW_PLUGIN_NODE_BINDING)
            .set(Tables.FW_PLUGIN_NODE_BINDING.STATUS, PluginBindingStatus.RELEASED.code())
            .set(Tables.FW_PLUGIN_NODE_BINDING.REVISION, Tables.FW_PLUGIN_NODE_BINDING.REVISION.plus(1))
            .set(Tables.FW_PLUGIN_NODE_BINDING.UPDATED_AT, currentOffsetDateTime())
            .where(Tables.FW_PLUGIN_NODE_BINDING.PLUGIN_ID.eq(pluginId)
                .and(Tables.FW_PLUGIN_NODE_BINDING.STATUS.eq(PluginBindingStatus.BOUND.code())))
            .execute();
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

        List<Record> boundNodes = lockBoundNodes(pluginId);

        Set<UUID> boundIds = boundNodes.stream()
            .map(row -> row.get(Tables.FW_NODE.ID))
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        if (!boundIds.equals(requested))
            throw new PluginNodeLifecycleConflictException(
                "Requested Node set does not match the plugin's complete bound Node set");

        for (Record node : boundNodes) {
            String currentStatus = node.get(Tables.FW_NODE.STATUS);
            if (!expectedStatus.equals(currentStatus))
                throw new PluginNodeLifecycleConflictException(
                    "Plugin Node " + node.get(Tables.FW_NODE.ID) + " must be " + expectedStatus
                        + " but is " + currentStatus);
        }

        for (Record node : boundNodes) {
            UUID nodeId = node.get(Tables.FW_NODE.ID);
            long revision = node.get(Tables.FW_NODE.REVISION);
            int updated = dsl.update(Tables.FW_NODE)
                .set(Tables.FW_NODE.STATUS, targetStatus)
                .set(Tables.FW_NODE.REVISION, Tables.FW_NODE.REVISION.plus(1))
                .set(Tables.FW_NODE.UPDATED_AT, currentOffsetDateTime())
                .where(Tables.FW_NODE.ID.eq(nodeId)
                    .and(Tables.FW_NODE.STATUS.eq(expectedStatus))
                    .and(Tables.FW_NODE.REVISION.eq(revision)))
                .execute();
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
