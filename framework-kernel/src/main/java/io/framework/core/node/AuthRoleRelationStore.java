package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AuthRoleRelationStore {
    private static final String MEMBERSHIP_RELATION = "AUTH.MEMBER_OF";
    private static final String ACTION_GRANT_RELATION = "AUTH.GRANTS_ACTION";

    private final NodeRelationService relations;
    private final NodeRelationAuditRepository audit;
    private final ObjectMapper objectMapper;

    public AuthRoleRelationStore(
            NodeRelationService relations,
            NodeRelationAuditRepository audit,
            ObjectMapper objectMapper) {
        this.relations = relations;
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    public NodeRelationDtos.RelationView createMembership(
            UUID humanNodeId, UUID roleNodeId, UUID actorHumanNodeId, OffsetDateTime validUntil) {
        NodeRelationDtos.CreateRequest request =
                new NodeRelationDtos.CreateRequest(
                        humanNodeId,
                        MEMBERSHIP_RELATION,
                        roleNodeId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        validUntil,
                        objectMapper.createObjectNode());
        return relations.createHumanRoleMembership(request, actorHumanNodeId);
    }

    public NodeRelationDtos.RelationView createActionGrant(
            UUID roleNodeId,
            UUID targetNodeId,
            String actionId,
            UUID actorHumanNodeId,
            OffsetDateTime validUntil) {
        var attributes = objectMapper.createObjectNode().put("actionId", actionId);
        NodeRelationDtos.CreateRequest request =
                new NodeRelationDtos.CreateRequest(
                        roleNodeId,
                        ACTION_GRANT_RELATION,
                        targetNodeId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        validUntil,
                        attributes);
        return relations.createHumanRoleActionGrant(request, actorHumanNodeId);
    }

    public NodeRelationDtos.RelationView findActionGrant(UUID relationId) {
        NodeRelationDtos.RelationView relation = relations.getHumanRoleActionGrant(relationId);
        if (!ACTION_GRANT_RELATION.equals(relation.relationType())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId())) {
            throw new IllegalArgumentException(
                    "NodeRelation is not a platform-managed role action grant");
        }
        return relation;
    }

    public NodeRelationDtos.RelationView revokeActionGrant(
            UUID relationId, long expectedRevision, UUID actorHumanNodeId) {
        return relations.revokeHumanRoleActionGrant(relationId, expectedRevision, actorHumanNodeId);
    }

    public UUID findActionGrantor(UUID relationId) {
        return audit.findFirstActorNodeId(relationId, "CREATE")
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Role action grant has no auditable grantor: "
                                                + relationId));
    }

    public OffsetDateTime findActionGrantTerminalAt(UUID relationId) {
        return audit.findTerminalAt(relationId).orElse(null);
    }

    public NodeRelationDtos.RelationView findMembership(UUID relationId) {
        NodeRelationDtos.RelationView relation = relations.getHumanRoleMembership(relationId);
        requireMembership(relation);
        return relation;
    }

    public NodeRelationDtos.RelationView revokeMembership(
            UUID relationId, long expectedRevision, UUID actorHumanNodeId) {
        return relations.revokeHumanRoleMembership(relationId, expectedRevision, actorHumanNodeId);
    }

    public UUID findGrantor(UUID relationId) {
        return audit.findFirstActorNodeId(relationId, "CREATE")
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Role membership has no auditable grantor: " + relationId));
    }

    public OffsetDateTime findTerminalAt(UUID relationId) {
        return audit.findTerminalAt(relationId).orElse(null);
    }

    private void requireMembership(NodeRelationDtos.RelationView relation) {
        if (!MEMBERSHIP_RELATION.equals(relation.relationType())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId())) {
            throw new IllegalArgumentException(
                    "NodeRelation is not a platform-managed HUMAN role membership");
        }
    }
}
