package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Owns relation expiry evidence and mutation audit serialization. Runs in the caller transaction so
 * state and evidence commit together.
 */
final class NodeRelationAuditService {

    NodeRelationAuditService(
            NodeRelationRepository relations,
            ObjectMapper objectMapper,
            NodeRelationAuditRepository audit) {
        this.relations = relations;
        this.objectMapper = objectMapper;
        this.audit = audit;
    }

    private final NodeRelationRepository relations;

    private final ObjectMapper objectMapper;

    private final NodeRelationAuditRepository audit;

    void expireDueAndAudit(OffsetDateTime now) {
        for (NodeRelationRepository.ExpiredRelation expired : relations.expireDue(now))
            appendFrameworkAudit(
                    expired.id(), expired.declaredByNodeId(), NodeCodes.AUDIT_EXPIRE, now);
    }

    void expireIfDueAndAudit(UUID relationId, OffsetDateTime now) {
        var before = relations.find(relationId);
        if (relations.expireIfDue(relationId, now) > 0 && before.isPresent())
            appendFrameworkAudit(
                    relationId, before.get().declaredByNodeId(), NodeCodes.AUDIT_EXPIRE, now);
    }

    void appendActorAudit(
            UUID relationId,
            RelationActorResolver.RelationActor actor,
            String operation,
            OffsetDateTime now) {
        ObjectNode context =
                objectMapper
                        .createObjectNode()
                        .put("origin", "platform-authorized")
                        .put("operation", operation)
                        .put("authorizationBasis", "PLATFORM_ADMINISTRATOR");
        if (actor.clientId() != null) context.put("clientId", actor.clientId());
        if (actor.instanceNodeId() != null)
            context.put("instanceNodeId", actor.instanceNodeId().toString());
        try {
            audit.append(
                    new NodeRelationAuditRepository.Event(
                            UUID.randomUUID(),
                            relationId,
                            actor.kind(),
                            actor.actorNodeId(),
                            actor.declarerNodeId(),
                            operation,
                            NodeCodes.AUDIT_ALLOW,
                            objectMapper.writeValueAsString(context),
                            now));
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Cannot record platform relation mutation audit event", exception);
        }
    }

    void appendFrameworkAudit(
            UUID relationId, UUID declaredByNodeId, String operation, OffsetDateTime now) {
        ObjectNode context =
                objectMapper
                        .createObjectNode()
                        .put("origin", "framework-internal")
                        .put("operation", operation);
        try {
            audit.append(
                    new NodeRelationAuditRepository.Event(
                            UUID.randomUUID(),
                            relationId,
                            NodeCodes.ACTOR_FRAMEWORK,
                            PlatformBootstrap.PLATFORM_NODE_ID,
                            declaredByNodeId,
                            operation,
                            NodeCodes.AUDIT_ALLOW,
                            objectMapper.writeValueAsString(context),
                            now));
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Cannot record relation mutation audit event", exception);
        }
    }

    String writeAuditContext(
            RelationActorResolver.RelationActor actor,
            NodeRelationDtos.CreateRequest request,
            String declarerPolicy) {
        ObjectNode context =
                objectMapper
                        .createObjectNode()
                        .put("relationType", request.relationType())
                        .put("sourceNodeId", request.sourceNodeId().toString())
                        .put("targetNodeId", request.targetNodeId().toString())
                        .put("declarerPolicy", declarerPolicy)
                        .put(
                                "authorizationBasis",
                                NodeCodes.ACTOR_FRAMEWORK.equals(actor.kind())
                                        ? "TRUSTED_FRAMEWORK_OPERATION"
                                        : actor.declarerNodeId().equals(request.sourceNodeId())
                                                ? "AUTHENTICATED_SOURCE_OWNER"
                                                : "AUTHENTICATED_PLATFORM_OPERATION");
        if (actor.clientId() != null) context.put("clientId", actor.clientId());
        if (actor.instanceNodeId() != null)
            context.put("instanceNodeId", actor.instanceNodeId().toString());
        if (NodeCodes.ACTOR_FRAMEWORK.equals(actor.kind()))
            context.put("origin", "framework-internal");
        try {
            return objectMapper.writeValueAsString(context);
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot serialize relation audit context", exception);
        }
    }
}
