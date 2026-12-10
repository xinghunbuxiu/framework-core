package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
public class AuthRoleRelationStore {
    private static final String MEMBERSHIP_RELATION = "AUTH.MEMBER_OF";

    private final NodeRelationService relations;
    private final NodeRelationAuditRepository audit;
    private final ObjectMapper objectMapper;

    public AuthRoleRelationStore(NodeRelationService relations,
                                 NodeRelationAuditRepository audit,
                                 ObjectMapper objectMapper) {
        this.relations = relations;
        this.audit = audit;
        this.objectMapper = objectMapper;
    }

    public NodeRelationDtos.RelationView createMembership(UUID humanNodeId, UUID roleNodeId,
                                                           UUID actorHumanNodeId,
                                                           OffsetDateTime validUntil) {
        NodeRelationDtos.CreateRequest request = new NodeRelationDtos.CreateRequest(
            humanNodeId,
            MEMBERSHIP_RELATION,
            roleNodeId,
            PlatformBootstrap.PLATFORM_NODE_ID,
            null,
            validUntil,
            objectMapper.createObjectNode()
        );
        return relations.createHumanRoleMembership(request, actorHumanNodeId);
    }

    public NodeRelationDtos.RelationView findMembership(UUID relationId) {
        NodeRelationDtos.RelationView relation = relations.getHumanRoleMembership(relationId);
        requireMembership(relation);
        return relation;
    }

    public NodeRelationDtos.RelationView revokeMembership(UUID relationId, long expectedRevision,
                                                           UUID actorHumanNodeId) {
        return relations.revokeHumanRoleMembership(relationId, expectedRevision, actorHumanNodeId);
    }

    public UUID findGrantor(UUID relationId) {
        return audit.findFirstActorNodeId(relationId, "CREATE")
            .orElseThrow(() -> new IllegalStateException(
                "Role membership has no auditable grantor: " + relationId));
    }

    public OffsetDateTime findTerminalAt(UUID relationId) {
        return audit.findTerminalAt(relationId).orElse(null);
    }

    private void requireMembership(NodeRelationDtos.RelationView relation) {
        if (!MEMBERSHIP_RELATION.equals(relation.relationType())
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId())) {
            throw new IllegalArgumentException("NodeRelation is not a platform-managed HUMAN role membership");
        }
    }
}
