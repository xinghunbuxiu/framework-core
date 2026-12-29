package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Narrow privileged relation operations for App action request review. Every privileged mutation
 * revalidates the authenticated HUMAN administrator context.
 */
@Service
public class AppAuthorizationRelationStore {
    private static final String APP_GRANT_RELATION = "APP.GRANTS_ACTION";

    private final NodeRelationService relations;
    private final ObjectMapper objectMapper;
    private final PlatformAdministratorGuard administratorGuard;

    public AppAuthorizationRelationStore(
            NodeRelationService relations,
            ObjectMapper objectMapper,
            PlatformAdministratorGuard administratorGuard) {
        this.relations = relations;
        this.objectMapper = objectMapper;
        this.administratorGuard = administratorGuard;
    }

    public NodeRelationDtos.RelationView findRequestForUpdate(UUID requestRelationId) {
        return relations.findAppActionRequestForUpdate(requestRelationId);
    }

    public NodeRelationDtos.RelationView revokeGrant(
            UUID grantRelationId, long expectedRevision, AuthenticatedContext actorContext) {
        UUID actorHumanNodeId = administratorGuard.requireHumanAdministrator(actorContext);
        return relations.revokeAppActionGrant(grantRelationId, expectedRevision, actorHumanNodeId);
    }

    public NodeRelationDtos.RelationView reject(
            UUID requestRelationId,
            NodeRelationDtos.RelationView request,
            AuthenticatedContext actorContext) {
        UUID actorHumanNodeId = administratorGuard.requireHumanAdministrator(actorContext);
        return relations.rejectAppActionRequest(
                requestRelationId, request.revision(), actorHumanNodeId);
    }

    public NodeRelationDtos.RelationView approve(
            UUID requestRelationId,
            NodeRelationDtos.RelationView request,
            AuthenticatedContext actorContext) {
        UUID actorHumanNodeId = administratorGuard.requireHumanAdministrator(actorContext);
        var attributes =
                objectMapper
                        .createObjectNode()
                        .put("actionId", request.attributes().path("actionId").asText())
                        .put("requestRelationId", requestRelationId.toString());
        var grantRequest =
                new NodeRelationDtos.CreateRequest(
                        request.sourceNodeId(),
                        APP_GRANT_RELATION,
                        request.targetNodeId(),
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        request.validFrom(),
                        request.validUntil(),
                        attributes);
        return relations.createAppActionGrant(grantRequest, actorHumanNodeId);
    }
}
