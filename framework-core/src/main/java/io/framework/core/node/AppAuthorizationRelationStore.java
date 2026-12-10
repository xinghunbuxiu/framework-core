package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Narrow privileged relation operations for App action request review.
 * Approval authority is checked by the Auth service before these methods are called.
 */
@Service
public class AppAuthorizationRelationStore {
    private static final String APP_GRANT_RELATION = "APP.GRANTS_ACTION";

    private final NodeRelationService relations;
    private final ObjectMapper objectMapper;

    public AppAuthorizationRelationStore(NodeRelationService relations, ObjectMapper objectMapper) {
        this.relations = relations;
        this.objectMapper = objectMapper;
    }

    public NodeRelationDtos.RelationView findRequestForUpdate(UUID requestRelationId) {
        return relations.findAppActionRequestForUpdate(requestRelationId);
    }

    public NodeRelationDtos.RelationView reject(UUID requestRelationId,
                                                 NodeRelationDtos.RelationView request,
                                                 UUID actorHumanNodeId) {
        return relations.rejectAppActionRequest(requestRelationId, request.revision(), actorHumanNodeId);
    }

    public NodeRelationDtos.RelationView approve(UUID requestRelationId,
                                                  NodeRelationDtos.RelationView request,
                                                  UUID actorHumanNodeId) {
        var attributes = objectMapper.createObjectNode()
            .put("actionId", request.attributes().path("actionId").asText())
            .put("requestRelationId", requestRelationId.toString());
        var grantRequest = new NodeRelationDtos.CreateRequest(
            request.sourceNodeId(), APP_GRANT_RELATION, request.targetNodeId(),
            PlatformBootstrap.PLATFORM_NODE_ID, request.validFrom(), request.validUntil(), attributes);
        return relations.createAppActionGrant(grantRequest, actorHumanNodeId);
    }
}
