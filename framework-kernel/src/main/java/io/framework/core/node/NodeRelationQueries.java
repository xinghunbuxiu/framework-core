package io.framework.core.node;

import io.framework.api.node.NodeStatus;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Owns relation reads and active endpoint checks in the caller transaction, including expiry
 * evidence before effective-state evaluation.
 */
final class NodeRelationQueries {

    NodeRelationQueries(
            NodeRelationRepository relations,
            NodeRepository nodes,
            NodeTypeRepository types,
            Clock clock) {
        this.relations = relations;
        this.nodes = nodes;
        this.types = types;
        this.clock = clock;
    }

    private final NodeRelationRepository relations;

    private final NodeRepository nodes;

    private final NodeTypeRepository types;

    private final Clock clock;

    NodeRelationDtos.RelationView get(UUID id) {
        return get(id, now());
    }

    NodeRelationDtos.RelationView get(UUID id, OffsetDateTime now) {
        var relation =
                relations
                        .find(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        Set<UUID> endpoints = new HashSet<>();
        endpoints.add(relation.sourceNodeId());
        endpoints.add(relation.targetNodeId());
        return withEffective(relation, nodes.activeNodeIds(endpoints), now);
    }

    NodeRelationDtos.PageView list(
            UUID sourceId, UUID targetId, String relationType, String status, int page, int size) {
        if (page < 0 || size < 1 || size > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        if (status != null && !status.isBlank() && !NodeRelationStatus.isKnown(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid relation status");
        OffsetDateTime now = now();
        var result = relations.list(sourceId, targetId, relationType, status, page, size);
        Set<UUID> endpointIds = new HashSet<>();
        result.items()
                .forEach(
                        item -> {
                            endpointIds.add(item.sourceNodeId());
                            endpointIds.add(item.targetNodeId());
                        });
        Set<UUID> activeIds = nodes.activeNodeIds(endpointIds);
        var items =
                result.items().stream().map(item -> withEffective(item, activeIds, now)).toList();
        return new NodeRelationDtos.PageView(items, result.page(), result.size(), result.total());
    }

    NodeRelationDtos.PageView listPendingAppActionRequests(UUID appNodeId, int page, int size) {
        if (appNodeId == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "appNodeId is required");
        if (page < 0 || size < 1 || size > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        OffsetDateTime now = now();
        var result = relations.listPendingAppActionRequests(appNodeId, page, size);
        Set<UUID> endpointIds = new HashSet<>();
        result.items()
                .forEach(
                        item -> {
                            endpointIds.add(item.sourceNodeId());
                            endpointIds.add(item.targetNodeId());
                        });
        Set<UUID> activeIds = nodes.activeNodeIds(endpointIds);
        var items =
                result.items().stream().map(item -> withEffective(item, activeIds, now)).toList();
        return new NodeRelationDtos.PageView(items, result.page(), result.size(), result.total());
    }

    NodeRelationDtos.RelationView withEffective(
            NodeRelationDtos.RelationView relation, Set<UUID> activeNodeIds, OffsetDateTime now) {
        boolean effective =
                NodeRelationStatus.ACTIVE.matches(relation.status())
                        && !relation.validFrom().isAfter(now)
                        && (relation.validUntil() == null || relation.validUntil().isAfter(now))
                        && activeNodeIds.contains(relation.sourceNodeId())
                        && activeNodeIds.contains(relation.targetNodeId());
        return new NodeRelationDtos.RelationView(
                relation.id(),
                relation.sourceNodeId(),
                relation.relationType(),
                relation.targetNodeId(),
                relation.declaredByNodeId(),
                relation.status(),
                effective,
                relation.uniquenessKey(),
                relation.attributes(),
                relation.validFrom(),
                relation.validUntil(),
                relation.revision(),
                relation.createdAt(),
                relation.updatedAt());
    }

    NodePair activeEndpoints(UUID sourceId, UUID targetId) {
        UUID firstId = sourceId.compareTo(targetId) <= 0 ? sourceId : targetId;
        UUID secondId = sourceId.compareTo(targetId) <= 0 ? targetId : sourceId;
        var first = activeNode(firstId, "Endpoint");
        var second = firstId.equals(secondId) ? first : activeNode(secondId, "Endpoint");
        return sourceId.equals(firstId) ? new NodePair(first, second) : new NodePair(second, first);
    }

    NodeDtos.NodeView activeNode(UUID id, String label) {
        var node =
                nodes.findForShare(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.UNPROCESSABLE_ENTITY,
                                                label + " Node not found"));
        if (!NodeStatus.ACTIVE.matches(node.status()))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, label + " Node must be active");
        return node;
    }

    NodeTypeDtos.NodeTypeView activeType(UUID id, String label) {
        var type =
                types.findForShare(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.UNPROCESSABLE_ENTITY,
                                                label + " NodeType not found"));
        if (!NodeTypeStatus.ACTIVE.matches(type.status()))
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, label + " NodeType must be active");
        return type;
    }

    OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }

    record NodePair(NodeDtos.NodeView source, NodeDtos.NodeView target) {}
}
