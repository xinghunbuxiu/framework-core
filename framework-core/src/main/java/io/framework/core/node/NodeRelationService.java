package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import io.framework.api.security.AuthenticatedContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class NodeRelationService {
    private final NodeRelationRepository relations;
    private final NodeRepository nodes;
    private final NodeTypeRepository types;
    private final ObjectMapper objectMapper;
    private final NodeSchemaValidator schemaValidator;
    private final Clock clock;
    private final RelationActorResolver actorResolver;
    private final NodeRelationAuditRepository audit;

    public NodeRelationService(NodeRelationRepository relations, NodeRepository nodes,
                               NodeTypeRepository types, ObjectMapper objectMapper,
                               NodeSchemaValidator schemaValidator, Clock clock,
                               RelationActorResolver actorResolver, NodeRelationAuditRepository audit) {
        this.relations = relations;
        this.nodes = nodes;
        this.types = types;
        this.objectMapper = objectMapper;
        this.schemaValidator = schemaValidator;
        this.clock = clock;
        this.actorResolver = actorResolver;
        this.audit = audit;
    }

    @Transactional
    public NodeRelationDtos.RelationView create(NodeRelationDtos.CreateRequest request, AuthenticatedContext context) {
        RelationActorResolver.RelationActor actor = actorResolver.resolve(context);
        if (!actor.declarerNodeId().equals(request.declaredByNodeId())
            || !actor.declarerNodeId().equals(request.sourceNodeId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "An authenticated principal may declare ordinary relations only from its own Node");
        activeNode(actor.actorNodeId(), "Authenticated actor");
        return createInternal(request, false, actor, false);
    }

    @Transactional
    NodeRelationDtos.RelationView createHumanRoleMembership(NodeRelationDtos.CreateRequest request,
                                                             UUID actorHumanNodeId) {
        if (!NodeCodes.AUTH_MEMBER_OF.equals(request.relationType())
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Human role membership must use the platform-managed AUTH.MEMBER_OF relation");
        }
        var actorNode = activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = activeType(actorNode.typeId(), "Authenticated actor");
        if (!NodeCodes.NAMESPACE_SYS.equals(actorType.namespace()) || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(actorType.code()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Platform membership mutation requires an authenticated HUMAN_IDENTITY actor");
        RelationActorResolver.RelationActor actor = new RelationActorResolver.RelationActor(
            NodeCodes.ACTOR_HUMAN, actorHumanNodeId, PlatformBootstrap.PLATFORM_NODE_ID, null, null);
        return createInternal(request, false, actor, true);
    }

    @Transactional
    void ensurePlatformAdministratorActionGrant(String actionId) {
        ensurePlatformAdministratorActionGrant(PlatformBootstrap.AUTH_NODE_ID, actionId);
    }

    @Transactional
    void ensurePlatformAdministratorActionGrant(UUID targetNodeId, String actionId) {
        if (targetNodeId == null || actionId == null || actionId.isBlank())
            throw new IllegalArgumentException("Platform action grant target and action ID are required");
        OffsetDateTime now = now();
        expireDueAndAudit(now);
        var existingStatus = relations.findLatestActionGrantStatus(
            PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, targetNodeId, actionId);
        if (existingStatus.isPresent()) {
            if (NodeRelationStatus.ACTIVE.matches(existingStatus.get())
                && relations.hasEffectiveActionGrant(PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                    targetNodeId, actionId, now)) return;
            throw new IllegalStateException("Reserved Platform Administrator action grant is not effective: "
                + actionId + " (" + existingStatus.get() + ")");
        }
        ObjectNode attributes = objectMapper.createObjectNode().put("actionId", actionId);
        createPlatformManaged(new NodeRelationDtos.CreateRequest(
            PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
            NodeCodes.AUTH_GRANTS_ACTION,
            targetNodeId,
            PlatformBootstrap.PLATFORM_NODE_ID,
            null, null, attributes));
    }

    @Transactional
    NodeRelationDtos.RelationView createPlatformManaged(NodeRelationDtos.CreateRequest request) {
        if (!PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Platform-managed relations must be declared by the Platform Node");
        return createInternal(request, false, new RelationActorResolver.RelationActor(
            NodeCodes.ACTOR_FRAMEWORK, PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, null, null), true);
    }

    @Transactional
    NodeRelationDtos.RelationView createSystem(NodeRelationDtos.CreateRequest request) {
        if (!request.relationType().startsWith("SYS."))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Trusted system mutation is restricted to SYS relations");
        if (!PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "System relations must be declared by the Platform Node");
        return createInternal(request, true, new RelationActorResolver.RelationActor(
            NodeCodes.ACTOR_FRAMEWORK, PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, null, null), true);
    }

    private NodeRelationDtos.RelationView createInternal(NodeRelationDtos.CreateRequest request, boolean trustedSystemCall,
                                                          RelationActorResolver.RelationActor actor,
                                                          boolean platformAuthorization) {
        OffsetDateTime now = now();
        expireDueAndAudit(now);
        NodePair endpoints = activeEndpoints(request.sourceNodeId(), request.targetNodeId());
        var source = endpoints.source();
        var target = endpoints.target();
        activeNode(request.declaredByNodeId(), "Declarer");
        var sourceType = activeType(source.typeId(), "Source");
        var targetType = activeType(target.typeId(), "Target");
        boolean systemRelation = request.relationType().startsWith("SYS.");
        if (systemRelation && !NodeCodes.NAMESPACE_SYS.equals(sourceType.namespace()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "SYS relations require a SYS source NodeType");
        if (systemRelation && (!trustedSystemCall
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId())))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "SYS relations can only be created by trusted Framework services");

        RelationRule rule = findRule(sourceType.relationRules(), request.relationType());
        if (!NodeCodes.ACTOR_FRAMEWORK.equals(actor.kind()) && !platformAuthorization
            && !"SOURCE_OWNER".equals(rule.declarerPolicy()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "This relation rule is restricted to platform declaration");
        validateTargetType(rule, targetType);
        validateAttributes(rule, request.attributes());
        if (request.sourceNodeId().equals(request.targetNodeId()) && !rule.allowSelf())
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Self relations are not allowed");

        OffsetDateTime validFrom = request.validFrom() == null ? now : request.validFrom();
        validateValidity(validFrom, request.validUntil(), now);
        String key = uniquenessKey(request, sourceType.id(), rule.uniqueness());
        lockInvariants(sourceType.id(), request.relationType(), request.sourceNodeId(),
            request.targetNodeId(), request.declaredByNodeId(), rule.uniqueness(), rule.acyclic(), request.attributes());
        if (relations.hasLiveKey(key, null, now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An equivalent live relation already exists");
        if (relations.hasCardinalityConflict(sourceType.id(), request.relationType(), request.sourceNodeId(),
            request.targetNodeId(), rule.cardinality(), null, now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Relation cardinality would be exceeded");
        if (rule.acyclic() && relations.createsCycle(sourceType.id(), request.sourceNodeId(), request.targetNodeId(), request.relationType(), now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Relation would create a cycle");

        UUID id = UUID.randomUUID();
        relations.insert(id, sourceType.id(), request, key, writeAttributes(request.attributes()), rule.allowSelf(), validFrom, now);
        audit.append(new NodeRelationAuditRepository.Event(
            UUID.randomUUID(), id, actor.kind(), actor.actorNodeId(), actor.declarerNodeId(),
            NodeCodes.AUDIT_CREATE, NodeCodes.AUDIT_ALLOW, writeAuditContext(actor, request, rule.declarerPolicy()), now));
        return get(id, now);
    }


    @Transactional
    NodeRelationDtos.RelationView createAppActionGrant(NodeRelationDtos.CreateRequest request,
                                                        UUID actorHumanNodeId) {
        if (!NodeCodes.APP_GRANTS_ACTION.equals(request.relationType())
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "App action grants must use the platform-managed APP.GRANTS_ACTION relation");
        var actorNode = activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = activeType(actorNode.typeId(), "Authenticated actor");
        if (!PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(actorType.id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "App action grant approval requires an authenticated HUMAN_IDENTITY actor");
        var appNode = activeNode(request.sourceNodeId(), "App");
        var appType = activeType(appNode.typeId(), "App");
        if (!PlatformBootstrap.APP_TYPE_ID.equals(appType.id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "APP.GRANTS_ACTION source must be an APP Node");
        if (!request.attributes().path("actionId").isTextual()
            || !request.attributes().path("requestRelationId").isTextual())
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "App action grant must identify its action and originating request");
        return createInternal(request, false, new RelationActorResolver.RelationActor(
            NodeCodes.ACTOR_HUMAN, actorHumanNodeId, PlatformBootstrap.PLATFORM_NODE_ID, null, null), true);
    }

    @Transactional
    NodeRelationDtos.RelationView findAppActionRequestForUpdate(UUID requestId) {
        var relation = relations.findForUpdate(requestId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "App action request not found"));
        UUID sourceTypeId = relations.findSourceNodeTypeId(requestId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "App action request not found"));
        if (!NodeCodes.APP_REQUESTS_ACTION.equals(relation.relationType())
            || !PlatformBootstrap.APP_TYPE_ID.equals(sourceTypeId)
            || !relation.sourceNodeId().equals(relation.declaredByNodeId())
            || relation.attributes() == null
            || !relation.attributes().path("actionId").isTextual()
            || !relation.attributes().path("manifestVersion").isTextual())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "App action request not found");
        return get(requestId, now());
    }

    @Transactional
    NodeRelationDtos.RelationView rejectAppActionRequest(UUID requestId, long expectedRevision,
                                                          UUID actorHumanNodeId) {
        var actorNode = activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = activeType(actorNode.typeId(), "Authenticated actor");
        if (!PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(actorType.id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "App request rejection requires an authenticated HUMAN_IDENTITY actor");
        var current = relations.findForUpdate(requestId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "App action request not found"));
        UUID sourceTypeId = relations.findSourceNodeTypeId(requestId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "App action request not found"));
        if (!NodeCodes.APP_REQUESTS_ACTION.equals(current.relationType())
            || !PlatformBootstrap.APP_TYPE_ID.equals(sourceTypeId)
            || !current.sourceNodeId().equals(current.declaredByNodeId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Only an App-owned action request can be rejected through this operation");
        if (!NodeRelationStatus.ACTIVE.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Only an active App action request can be rejected");
        OffsetDateTime now = now();
        if (relations.transition(requestId, NodeRelationStatus.ACTIVE.code(), NodeRelationStatus.REVOKED.code(), expectedRevision, now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "App request revision conflict");
        ObjectNode context = objectMapper.createObjectNode()
            .put("origin", "app-authorization-review")
            .put("operation", "REJECT_REQUEST")
            .put("authorizationBasis", "PLATFORM_ADMINISTRATOR_MEMBERSHIP")
            .put("relationType", NodeCodes.APP_REQUESTS_ACTION);
        try {
            audit.append(new NodeRelationAuditRepository.Event(
                UUID.randomUUID(), requestId, NodeCodes.ACTOR_HUMAN, actorHumanNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID, NodeCodes.AUDIT_REVOKE, NodeCodes.AUDIT_ALLOW,
                writeAttributes(context), now));
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Cannot record App request rejection audit", exception);
        }
        return get(requestId, now);
    }

    @Transactional
    NodeRelationDtos.RelationView revokeAppActionGrant(UUID grantId, long expectedRevision,
                                                        UUID actorHumanNodeId) {
        var actorNode = activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = activeType(actorNode.typeId(), "Authenticated actor");
        if (!PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(actorType.id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "App action grant revocation requires an authenticated HUMAN_IDENTITY actor");
        var grant = relations.findForUpdate(grantId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "App action grant not found"));
        UUID appTypeId = relations.findSourceNodeTypeId(grantId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "App action grant not found"));
        if (!NodeCodes.APP_GRANTS_ACTION.equals(grant.relationType())
            || !PlatformBootstrap.APP_TYPE_ID.equals(appTypeId)
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(grant.declaredByNodeId())
            || grant.attributes() == null
            || !grant.attributes().path("actionId").isTextual()
            || !grant.attributes().path("requestRelationId").isTextual())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Only platform-managed App action grants can use this transition");
        if (!NodeRelationStatus.ACTIVE.matches(grant.status()) && !NodeRelationStatus.SUSPENDED.matches(grant.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Revoked or expired App action grants are immutable");
        final UUID requestId;
        try {
            requestId = UUID.fromString(grant.attributes().path("requestRelationId").asText());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "App action grant has invalid request provenance");
        }
        var request = relations.findForUpdate(requestId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.CONFLICT, "App action grant request provenance is missing"));
        UUID requestTypeId = relations.findSourceNodeTypeId(requestId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.CONFLICT, "App action grant request provenance is missing"));
        if (!NodeCodes.APP_REQUESTS_ACTION.equals(request.relationType())
            || !PlatformBootstrap.APP_TYPE_ID.equals(requestTypeId)
            || !request.sourceNodeId().equals(grant.sourceNodeId())
            || !request.targetNodeId().equals(grant.targetNodeId())
            || !request.sourceNodeId().equals(request.declaredByNodeId())
            || request.attributes() == null
            || !grant.attributes().path("actionId").asText().equals(request.attributes().path("actionId").asText()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "App action grant request provenance does not match the grant");
        OffsetDateTime now = now();
        if (relations.transition(grantId, grant.status(), NodeRelationStatus.REVOKED.code(), expectedRevision, now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "App action grant revision conflict");
        if (NodeRelationStatus.ACTIVE.matches(request.status()) || NodeRelationStatus.SUSPENDED.matches(request.status())) {
            if (relations.transition(requestId, request.status(), NodeRelationStatus.REVOKED.code(), request.revision(), now) == 0)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "App action request revision conflict");
        }
        ObjectNode context = objectMapper.createObjectNode()
            .put("origin", "app-authorization-review")
            .put("authorizationBasis", "PLATFORM_ADMINISTRATOR_MEMBERSHIP")
            .put("actionId", grant.attributes().path("actionId").asText())
            .put("requestRelationId", requestId.toString());
        ObjectNode grantAuditContext = context.deepCopy()
            .put("operation", "REVOKE_APP_ACTION_GRANT");
        ObjectNode requestAuditContext = context.deepCopy()
            .put("operation", "CLOSE_AFTER_GRANT_REVOCATION");
        try {
            audit.append(new NodeRelationAuditRepository.Event(
                UUID.randomUUID(), grantId, NodeCodes.ACTOR_HUMAN, actorHumanNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID, NodeCodes.AUDIT_REVOKE, NodeCodes.AUDIT_ALLOW,
                writeAttributes(grantAuditContext), now));
            audit.append(new NodeRelationAuditRepository.Event(
                UUID.randomUUID(), requestId, NodeCodes.ACTOR_HUMAN, actorHumanNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID, NodeCodes.AUDIT_REVOKE, NodeCodes.AUDIT_ALLOW,
                writeAttributes(requestAuditContext), now));
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Cannot record App action grant revocation audit", exception);
        }
        return get(grantId, now);
    }

    @Transactional
    NodeRelationDtos.RelationView createHumanRoleActionGrant(NodeRelationDtos.CreateRequest request,
                                                              UUID actorHumanNodeId) {
        if (!NodeCodes.AUTH_GRANTS_ACTION.equals(request.relationType())
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Human role action grants must use the platform-managed AUTH.GRANTS_ACTION relation");
        }
        var actorNode = activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = activeType(actorNode.typeId(), "Authenticated actor");
        if (!NodeCodes.NAMESPACE_SYS.equals(actorType.namespace()) || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(actorType.code()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Role grant mutation requires an authenticated HUMAN_IDENTITY actor");
        var sourceNode = activeNode(request.sourceNodeId(), "Role");
        var sourceType = activeType(sourceNode.typeId(), "Role");
        if (!PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(sourceType.id()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "AUTH.GRANTS_ACTION source must be an AUTH_ROLE Node");
        return createInternal(request, false, new RelationActorResolver.RelationActor(
            NodeCodes.ACTOR_HUMAN, actorHumanNodeId, PlatformBootstrap.PLATFORM_NODE_ID, null, null), true);
    }

    @Transactional
    NodeRelationDtos.RelationView importLegacyRoleActionGrant(
        UUID relationId, UUID roleNodeId, UUID targetNodeId, String actionId, UUID grantorHumanNodeId,
        String legacyStatus, long revision, OffsetDateTime validFrom, OffsetDateTime validUntil,
        OffsetDateTime revokedAt, OffsetDateTime createdAt, OffsetDateTime updatedAt, OffsetDateTime now) {
        var endpoints = activeEndpoints(roleNodeId, targetNodeId);
        var role = endpoints.source();
        var target = endpoints.target();
        var roleType = activeType(role.typeId(), "Role");
        if (!PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(roleType.id()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Legacy permission role is not an active AUTH_ROLE Node");
        var targetType = activeType(target.typeId(), "Action target");
        activeNode(PlatformBootstrap.PLATFORM_NODE_ID, "Platform declarer");
        var grantor = nodes.findForShare(grantorHumanNodeId).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Legacy grantor HUMAN Node not found"));
        var grantorType = activeType(grantor.typeId(), "Legacy grantor");
        if (!NodeCodes.NAMESPACE_SYS.equals(grantorType.namespace()) || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(grantorType.code()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Legacy grantor must reference a HUMAN_IDENTITY NodeType");
        if (revision < 1 || validFrom == null || createdAt == null || updatedAt == null
            || validUntil != null && !validUntil.isAfter(validFrom))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Legacy permission lifecycle metadata is invalid");
        ObjectNode attributes = objectMapper.createObjectNode().put("actionId", actionId);
        NodeRelationDtos.CreateRequest request = new NodeRelationDtos.CreateRequest(
            roleNodeId, NodeCodes.AUTH_GRANTS_ACTION, targetNodeId, PlatformBootstrap.PLATFORM_NODE_ID,
            validFrom, validUntil, attributes);
        RelationRule rule = findRule(roleType.relationRules(), request.relationType());
        validateTargetType(rule, targetType);
        validateAttributes(rule, attributes);
        String key = uniquenessKey(request, roleType.id(), rule.uniqueness());
        lockInvariants(roleType.id(), request.relationType(), roleNodeId, targetNodeId,
            PlatformBootstrap.PLATFORM_NODE_ID, rule.uniqueness(), rule.acyclic(), attributes);
        String status;
        if (NodeRelationStatus.REVOKED.matches(legacyStatus)) {
            status = NodeRelationStatus.REVOKED.code();
        } else if (NodeRelationStatus.EXPIRED.matches(legacyStatus)) {
            status = NodeRelationStatus.EXPIRED.code();
        } else if (NodeRelationStatus.ACTIVE.matches(legacyStatus)) {
            status = validUntil != null && !validUntil.isAfter(now)
                ? NodeRelationStatus.EXPIRED.code() : NodeRelationStatus.ACTIVE.code();
        } else {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Unsupported legacy permission status");
        }
        if (NodeRelationStatus.ACTIVE.matches(status)) {
            if (relations.hasLiveKey(key, null, now))
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An equivalent live role action grant already exists");
            if (relations.hasCardinalityConflict(roleType.id(), request.relationType(), roleNodeId,
                targetNodeId, rule.cardinality(), null, now))
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Role action grant cardinality would be exceeded");
        }
        relations.insertMigrated(relationId, roleType.id(), request, key,
            writeAttributes(attributes), rule.allowSelf(), status, validFrom, validUntil,
            revision, createdAt, updatedAt);
        ObjectNode auditContext = objectMapper.createObjectNode()
            .put("origin", "legacy-authorization-migration")
            .put("legacyRecordType", "ROLE_PERMISSION")
            .put("legacyRecordId", relationId.toString())
            .put("legacyStatus", legacyStatus)
            .put("legacyRevision", revision)
            .put("legacyGrantedAt", createdAt.toString());
        if (validUntil != null) auditContext.put("legacyValidUntil", validUntil.toString());
        audit.append(new NodeRelationAuditRepository.Event(
            UUID.randomUUID(), relationId, NodeCodes.ACTOR_HUMAN, grantorHumanNodeId,
            PlatformBootstrap.PLATFORM_NODE_ID, NodeCodes.AUDIT_CREATE, NodeCodes.AUDIT_ALLOW,
            writeAttributes(auditContext), createdAt));
        if (!NodeRelationStatus.ACTIVE.matches(status)) {
            OffsetDateTime terminalAt = revokedAt != null ? revokedAt : validUntil;
            if (terminalAt == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Terminal legacy permission must preserve its terminal timestamp");
            }
            ObjectNode terminalContext = objectMapper.createObjectNode()
                .put("origin", "legacy-authorization-migration")
                .put("legacyRecordType", "ROLE_PERMISSION")
                .put("legacyRecordId", relationId.toString())
                .put("legacyStatus", legacyStatus);
            audit.append(new NodeRelationAuditRepository.Event(
                UUID.randomUUID(), relationId, NodeCodes.ACTOR_HUMAN, grantorHumanNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID,
                NodeRelationStatus.REVOKED.matches(status) ? NodeCodes.AUDIT_REVOKE : NodeCodes.AUDIT_EXPIRE,
                NodeCodes.AUDIT_ALLOW, writeAttributes(terminalContext), terminalAt));
        }
        return get(relationId, now);
    }

    @Transactional
    NodeRelationDtos.RelationView getHumanRoleActionGrant(UUID id) {
        var relation = relations.find(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Role action grant not found"));
        UUID sourceTypeId = relations.findSourceNodeTypeId(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Role action grant not found"));
        var source = nodes.findForShare(relation.sourceNodeId()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Grant role Node not found"));
        if (!NodeCodes.AUTH_GRANTS_ACTION.equals(relation.relationType())
            || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(sourceTypeId)
            || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(source.typeId())
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId())
            || relation.attributes() == null || !relation.attributes().path("actionId").isTextual()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "HUMAN role action grant not found");
        }
        return get(id, now());
    }

    @Transactional
    NodeRelationDtos.RelationView revokeHumanRoleActionGrant(UUID id, long expectedRevision,
                                                              UUID actorHumanNodeId) {
        var actorNode = activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = activeType(actorNode.typeId(), "Authenticated actor");
        if (!NodeCodes.NAMESPACE_SYS.equals(actorType.namespace()) || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(actorType.code()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Role grant mutation requires an authenticated HUMAN_IDENTITY actor");
        OffsetDateTime now = now();
        var current = relations.findForUpdate(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Role action grant not found"));
        UUID sourceTypeId = relations.findSourceNodeTypeId(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Role action grant not found"));
        if (!NodeCodes.AUTH_GRANTS_ACTION.equals(current.relationType())
            || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(sourceTypeId)
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(current.declaredByNodeId())
            || current.attributes() == null || !current.attributes().path("actionId").isTextual())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Only platform-managed HUMAN role action grants can use this transition");
        assertNotReservedPlatformAuthGrant(current, "revoked");
        if (!NodeRelationStatus.ACTIVE.matches(current.status()) && !NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Revoked or expired role action grants are immutable");
        if (relations.transition(id, current.status(), NodeRelationStatus.REVOKED.code(), expectedRevision, now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeRelation revision conflict");
        ObjectNode context = objectMapper.createObjectNode()
            .put("origin", "auth-role-management")
            .put("authorizationBasis", "PLATFORM_ADMINISTRATOR_MEMBERSHIP")
            .put("relationType", NodeCodes.AUTH_GRANTS_ACTION)
            .put("actionId", current.attributes().path("actionId").asText());
        try {
            audit.append(new NodeRelationAuditRepository.Event(
                UUID.randomUUID(), id, NodeCodes.ACTOR_HUMAN, actorHumanNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID, NodeCodes.AUDIT_REVOKE, NodeCodes.AUDIT_ALLOW,
                objectMapper.writeValueAsString(context), now));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot record role action grant revocation audit", exception);
        }
        return get(id, now);
    }

    // Endpoint FOR SHARE locks keep the relation's Node type/status checks stable during this read.
    @Transactional
    NodeRelationDtos.RelationView getHumanRoleMembership(UUID id) {
        var relation = relations.find(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Role membership not found"));
        UUID sourceTypeId = relations.findSourceNodeTypeId(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Role membership not found"));
        var source = nodes.findForShare(relation.sourceNodeId()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Membership HUMAN Node not found"));
        var target = nodes.findForShare(relation.targetNodeId()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Membership role Node not found"));
        if (!NodeCodes.AUTH_MEMBER_OF.equals(relation.relationType())
            || !PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(sourceTypeId)
            || !PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(source.typeId())
            || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(target.typeId())
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "HUMAN role membership not found");
        }
        return get(id, now());
    }

    @Transactional
    public NodeRelationDtos.RelationView get(UUID id) {
        return get(id, now());
    }

    private NodeRelationDtos.RelationView get(UUID id, OffsetDateTime now) {
        var relation = relations.find(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        Set<UUID> endpoints = new HashSet<>();
        endpoints.add(relation.sourceNodeId());
        endpoints.add(relation.targetNodeId());
        return withEffective(relation, nodes.activeNodeIds(endpoints), now);
    }

    @Transactional
    NodeRelationDtos.RelationView update(UUID id, NodeRelationDtos.UpdateRequest request) {
        OffsetDateTime now = now();
        expireIfDueAndAudit(id, now);
        var current = relations.findForUpdate(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        assertNotReservedPlatformAuthGrant(current, "updated");
        if (!NodeRelationStatus.ACTIVE.matches(current.status()) && !NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Terminal relations cannot be updated");
        validateValidity(current.validFrom(), request.validUntil(), now);
        if (relations.updateValidity(id, request.validUntil(), request.expectedRevision(), now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeRelation revision conflict");
        appendFrameworkAudit(id, current.declaredByNodeId(), NodeCodes.AUDIT_UPDATE_VALIDITY, now);
        return get(id, now);
    }

    @Transactional
    NodeRelationDtos.RelationView suspend(UUID id, long expectedRevision) {
        OffsetDateTime now = now();
        relations.expireIfDue(id, now);
        var current = relations.findForUpdate(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        assertNotReservedPlatformAuthGrant(current, "suspended");
        if (!NodeRelationStatus.ACTIVE.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only active relations can be suspended");
        if (relations.transition(id, NodeRelationStatus.ACTIVE.code(), NodeRelationStatus.SUSPENDED.code(), expectedRevision, now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeRelation revision conflict");
        appendFrameworkAudit(id, current.declaredByNodeId(), NodeCodes.AUDIT_SUSPEND, now);
        return get(id, now);
    }

    @Transactional
    NodeRelationDtos.RelationView activate(UUID id, long expectedRevision) {
        OffsetDateTime now = now();
        UUID sourceNodeTypeId = relations.findSourceNodeTypeId(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        var sourceType = activeType(sourceNodeTypeId, "Source");
        relations.expireIfDue(id, now);
        var current = relations.findForUpdate(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        assertNotReservedPlatformAuthGrant(current, "reactivated");
        if (!NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only suspended relations can be reactivated");
        NodePair endpoints = activeEndpoints(current.sourceNodeId(), current.targetNodeId());
        if (!sourceType.id().equals(endpoints.source().typeId()))
            throw new IllegalStateException("Relation source NodeType snapshot does not match its source Node");
        var targetType = activeType(endpoints.target().typeId(), "Target");
        RelationRule rule = findRule(sourceType.relationRules(), current.relationType());
        validateTargetType(rule, targetType);
        validateAttributes(rule, current.attributes());
        if (current.sourceNodeId().equals(current.targetNodeId()) && !rule.allowSelf())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Current relation violates the self-edge policy");
        lockInvariants(sourceType.id(), current.relationType(), current.sourceNodeId(),
            current.targetNodeId(), current.declaredByNodeId(), rule.uniqueness(), rule.acyclic(), current.attributes());
        if (relations.hasLiveKey(current.uniquenessKey().toString(), id, now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Relation uniqueness key is already in use");
        if (relations.hasCardinalityConflict(sourceType.id(), current.relationType(), current.sourceNodeId(),
            current.targetNodeId(), rule.cardinality(), id, now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Relation cardinality would be exceeded");
        if (rule.acyclic() && relations.createsCycle(sourceType.id(), current.sourceNodeId(),
            current.targetNodeId(), current.relationType(), now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Relation would create a cycle");
        if (relations.transition(id, NodeRelationStatus.SUSPENDED.code(), NodeRelationStatus.ACTIVE.code(), expectedRevision, now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeRelation revision conflict");
        appendFrameworkAudit(id, current.declaredByNodeId(), NodeCodes.AUDIT_ACTIVATE, now);
        return get(id, now);
    }

    @Transactional
    NodeRelationDtos.RelationView revokeHumanRoleMembership(UUID id, long expectedRevision,
                                                             UUID actorHumanNodeId) {
        var actorNode = activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = activeType(actorNode.typeId(), "Authenticated actor");
        if (!NodeCodes.NAMESPACE_SYS.equals(actorType.namespace()) || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(actorType.code()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Platform membership mutation requires an authenticated HUMAN_IDENTITY actor");
        OffsetDateTime now = now();
        var current = relations.findForUpdate(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        UUID sourceTypeId = relations.findSourceNodeTypeId(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        var sourceType = activeType(sourceTypeId, "Source");
        var targetNode = nodes.findForShare(current.targetNodeId()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "Membership role Node not found"));
        if (!NodeCodes.AUTH_MEMBER_OF.equals(current.relationType())
            || !PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(sourceType.id())
            || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(targetNode.typeId())
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(current.declaredByNodeId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Only platform-managed HUMAN role memberships can use this transition");
        }
        if (!NodeRelationStatus.ACTIVE.matches(current.status()) && !NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Revoked or expired memberships are immutable");
        if (relations.transition(id, current.status(), NodeRelationStatus.REVOKED.code(), expectedRevision, now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeRelation revision conflict");
        ObjectNode context = objectMapper.createObjectNode()
            .put("origin", "auth-role-management")
            .put("authorizationBasis", "AUTHENTICATED_PLATFORM_OPERATION")
            .put("relationType", NodeCodes.AUTH_MEMBER_OF);
        try {
            audit.append(new NodeRelationAuditRepository.Event(
                UUID.randomUUID(), id, NodeCodes.ACTOR_HUMAN, actorHumanNodeId,
                PlatformBootstrap.PLATFORM_NODE_ID, NodeCodes.AUDIT_REVOKE, NodeCodes.AUDIT_ALLOW,
                objectMapper.writeValueAsString(context), now));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot record role membership revocation audit", exception);
        }
        return get(id, now);
    }

    @Transactional
    void revoke(UUID id, long expectedRevision) {
        OffsetDateTime now = now();
        relations.expireIfDue(id, now);
        var current = relations.findForUpdate(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        if (!NodeRelationStatus.ACTIVE.matches(current.status()) && !NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Revoked or expired relations are immutable");
        if (relations.transition(id, current.status(), NodeRelationStatus.REVOKED.code(), expectedRevision, now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeRelation revision conflict");
        appendFrameworkAudit(id, current.declaredByNodeId(), NodeCodes.AUDIT_REVOKE, now);
    }

    @Transactional
    NodeRelationDtos.RelationView createPlatformAuthorized(NodeRelationDtos.CreateRequest request,
                                                            AuthenticatedContext context) {
        RelationActorResolver.RelationActor actor = actorResolver.resolve(context);
        if (!NodeCodes.ACTOR_HUMAN.equals(actor.kind()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "A HUMAN principal is required for platform-authorized relation creation");
        return createInternal(request, false, actor, true);
    }

    @Transactional
    NodeRelationDtos.RelationView revokePlatformAuthorized(UUID id, long expectedRevision,
                                                            String requiredRelationType,
                                                            UUID requiredSourceTypeId,
                                                            UUID requiredTargetNodeId,
                                                            AuthenticatedContext context) {
        RelationActorResolver.RelationActor actor = actorResolver.resolve(context);
        if (!NodeCodes.ACTOR_HUMAN.equals(actor.kind()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "A HUMAN principal is required for platform-authorized relation revocation");
        OffsetDateTime now = now();
        expireIfDueAndAudit(id, now);
        var current = relations.findForUpdate(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation not found"));
        var source = nodes.findForShare(current.sourceNodeId()).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.NOT_FOUND, "NodeRelation source Node not found"));
        if (!requiredRelationType.equals(current.relationType())
            || !requiredSourceTypeId.equals(source.typeId())
            || !requiredTargetNodeId.equals(current.targetNodeId())
            || !PlatformBootstrap.PLATFORM_NODE_ID.equals(current.declaredByNodeId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Platform relation not found");
        }
        if (!NodeRelationStatus.ACTIVE.matches(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Only active platform relations can be revoked");
        if (relations.transition(id, NodeRelationStatus.ACTIVE.code(), NodeRelationStatus.REVOKED.code(), expectedRevision, now) == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "NodeRelation revision conflict");
        appendActorAudit(id, actor, NodeCodes.AUDIT_REVOKE, now);
        return relations.find(id).orElseThrow(() ->
            new IllegalStateException("Revoked NodeRelation disappeared"));
    }

    @Transactional
    public NodeRelationDtos.PageView list(UUID sourceId, UUID targetId, String relationType,
                                          String status, int page, int size) {
        if (page < 0 || size < 1 || size > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        if (status != null && !status.isBlank()
            && !NodeRelationStatus.isKnown(status))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid relation status");
        OffsetDateTime now = now();
        var result = relations.list(sourceId, targetId, relationType, status, page, size);
        Set<UUID> endpointIds = new HashSet<>();
        result.items().forEach(item -> {
            endpointIds.add(item.sourceNodeId());
            endpointIds.add(item.targetNodeId());
        });
        Set<UUID> activeIds = nodes.activeNodeIds(endpointIds);
        var items = result.items().stream().map(item -> withEffective(item, activeIds, now)).toList();
        return new NodeRelationDtos.PageView(items, result.page(), result.size(), result.total());
    }

    private NodeRelationDtos.RelationView withEffective(NodeRelationDtos.RelationView relation,
                                                          Set<UUID> activeNodeIds, OffsetDateTime now) {
        boolean effective = NodeRelationStatus.ACTIVE.matches(relation.status())
            && !relation.validFrom().isAfter(now)
            && (relation.validUntil() == null || relation.validUntil().isAfter(now))
            && activeNodeIds.contains(relation.sourceNodeId())
            && activeNodeIds.contains(relation.targetNodeId());
        return new NodeRelationDtos.RelationView(relation.id(), relation.sourceNodeId(),
            relation.relationType(), relation.targetNodeId(), relation.declaredByNodeId(),
            relation.status(), effective, relation.uniquenessKey(), relation.attributes(), relation.validFrom(),
            relation.validUntil(), relation.revision(), relation.createdAt(), relation.updatedAt());
    }

    private NodePair activeEndpoints(UUID sourceId, UUID targetId) {
        UUID firstId = sourceId.compareTo(targetId) <= 0 ? sourceId : targetId;
        UUID secondId = sourceId.compareTo(targetId) <= 0 ? targetId : sourceId;
        var first = activeNode(firstId, "Endpoint");
        var second = firstId.equals(secondId) ? first : activeNode(secondId, "Endpoint");
        return sourceId.equals(firstId) ? new NodePair(first, second) : new NodePair(second, first);
    }

    private NodeDtos.NodeView activeNode(UUID id, String label) {
        var node = nodes.findForShare(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, label + " Node not found"));
        if (!NodeStatus.ACTIVE.matches(node.status()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, label + " Node must be active");
        return node;
    }

    private NodeTypeDtos.NodeTypeView activeType(UUID id, String label) {
        var type = types.findForShare(id).orElseThrow(() ->
            new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, label + " NodeType not found"));
        if (!NodeTypeStatus.ACTIVE.matches(type.status()))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, label + " NodeType must be active");
        return type;
    }

    private void validateTargetType(RelationRule rule, NodeTypeDtos.NodeTypeView targetType) {
        String identity = targetType.namespace() + "/" + targetType.code();
        if (!rule.targetTypes().isEmpty() && !rule.targetTypes().contains(identity))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Target NodeType is not allowed by relation rules");
    }

    private void validateValidity(OffsetDateTime validFrom, OffsetDateTime validUntil, OffsetDateTime now) {
        if (validUntil != null && !validUntil.isAfter(validFrom))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "validUntil must be later than validFrom");
        if (validUntil != null && !validUntil.isAfter(now))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "validUntil must be in the future");
    }

    private RelationRule findRule(JsonNode rules, String relationType) {
        JsonNode outgoing = rules == null ? null : rules.get("outgoing");
        if (rules == null || rules.path("schemaVersion").asInt(-1) != 2
            || outgoing == null || !outgoing.isArray())
            throw new IllegalStateException("Stored NodeType relationRules violate schemaVersion 2");
        for (JsonNode item : outgoing) {
            if (!item.isObject() || !relationType.equals(text(item, "type"))) continue;
            JsonNode targets = item.get("targetTypes");
            JsonNode cardinalityNode = item.get("cardinality");
            JsonNode uniquenessNode = item.get("uniqueness");
            JsonNode allowSelfNode = item.get("allowSelf");
            JsonNode acyclicNode = item.get("acyclic");
            if (targets == null || !targets.isArray()
                || cardinalityNode == null || !cardinalityNode.isTextual()
                || uniquenessNode == null || !uniquenessNode.isTextual()
                || allowSelfNode == null || !allowSelfNode.isBoolean()
                || acyclicNode == null || !acyclicNode.isBoolean()) {
                throw new IllegalStateException("Stored relation rule violates the v2 contract: " + relationType);
            }
            Set<String> targetTypes = new HashSet<>();
            for (JsonNode value : targets) {
                if (!value.isTextual())
                    throw new IllegalStateException("Stored relation targetTypes contains a non-string value");
                targetTypes.add(value.asText());
            }
            String cardinality = cardinalityNode.asText();
            String uniqueness = uniquenessNode.asText();
            if (!Set.of("ONE_TO_ONE","ONE_TO_MANY","MANY_TO_ONE","MANY_TO_MANY").contains(cardinality)
                || !Set.of("GLOBAL","PER_DECLARER","PER_SOURCE").contains(uniqueness)) {
                throw new IllegalStateException("Stored relation rule contains an unsupported invariant: " + relationType);
            }
            String declarerPolicy = text(item, "declarerPolicy");
            if (!Set.of("SOURCE_OWNER", "PLATFORM_ONLY").contains(declarerPolicy))
                throw new IllegalStateException("Stored relation rule has an unsupported declarerPolicy: " + relationType);
            return new RelationRule(targetTypes, cardinality, uniqueness, declarerPolicy,
                allowSelfNode.asBoolean(), acyclicNode.asBoolean(), item.get("attributesSchema"));
        }
        throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
            "Relation type is not allowed by source NodeType: " + relationType);
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText() : null;
    }

    private void lockInvariants(UUID sourceNodeTypeId, String relationType, UUID sourceNodeId,
                                UUID targetNodeId, UUID declaredByNodeId,
                                String uniquenessMode, boolean acyclic, JsonNode attributes) {
        List<String> lockKeys = new ArrayList<>();
        String uniquenessIdentity = uniquenessMode + ":" + sourceNodeTypeId + ":" + relationType + ":" + sourceNodeId;
        if (!"PER_SOURCE".equals(uniquenessMode)) uniquenessIdentity += ":" + targetNodeId;
        if ("PER_DECLARER".equals(uniquenessMode)) uniquenessIdentity += ":" + declaredByNodeId;
        JsonNode actionId = attributes == null ? null : attributes.get("actionId");
        if (isActionScopedRelation(relationType) && actionId != null && actionId.isTextual())
            uniquenessIdentity += ":actionId:" + actionId.asText();
        lockKeys.add("node-relation:uniqueness:" + uniquenessIdentity);
        lockKeys.add("node-relation:outgoing:" + sourceNodeTypeId + ":" + relationType + ":" + sourceNodeId);
        lockKeys.add("node-relation:incoming:" + sourceNodeTypeId + ":" + relationType + ":" + targetNodeId);
        if (acyclic) {
            lockKeys.add("node-relation:graph:" + sourceNodeTypeId + ":" + relationType);
        }
        relations.acquireInvariantLocks(lockKeys);
    }

    private boolean isActionScopedRelation(String relationType) {
        return NodeCodes.AUTH_GRANTS_ACTION.equals(relationType)
            || NodeCodes.APP_GRANTS_ACTION.equals(relationType)
            || NodeCodes.APP_REQUESTS_ACTION.equals(relationType);
    }

    private String uniquenessKey(NodeRelationDtos.CreateRequest request, UUID sourceNodeTypeId, String mode) {
        ObjectNode key = objectMapper.createObjectNode();
        key.put("mode", mode);
        key.put("sourceNodeTypeId", sourceNodeTypeId.toString());
        key.put("relationType", request.relationType());
        key.put("sourceNodeId", request.sourceNodeId().toString());
        if (!"PER_SOURCE".equals(mode)) key.put("targetNodeId", request.targetNodeId().toString());
        if ("PER_DECLARER".equals(mode)) key.put("declaredByNodeId", request.declaredByNodeId().toString());
        JsonNode actionId = request.attributes() == null ? null : request.attributes().get("actionId");
        if (isActionScopedRelation(request.relationType()) && actionId != null && actionId.isTextual())
            key.put("actionId", actionId.asText());
        try { return objectMapper.writeValueAsString(key); }
        catch (Exception e) { throw new IllegalStateException("Cannot serialize relation uniqueness key", e); }
    }

    private void validateAttributes(RelationRule rule, JsonNode attributes) {
        if (attributes == null || !attributes.isObject())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Relation attributes must be a JSON object");
        if (rule.attributesSchema() == null) {
            if (!attributes.isEmpty())
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Relation rule does not declare attributesSchema; only empty attributes are allowed");
            return;
        }
        schemaValidator.validate(rule.attributesSchema(), attributes);
    }

    @Transactional
    public void expireDueRelations() {
        expireDueAndAudit(now());
    }

    private void expireDueAndAudit(OffsetDateTime now) {
        for (NodeRelationRepository.ExpiredRelation expired : relations.expireDue(now))
            appendFrameworkAudit(expired.id(), expired.declaredByNodeId(), NodeCodes.AUDIT_EXPIRE, now);
    }

    private void expireIfDueAndAudit(UUID relationId, OffsetDateTime now) {
        var before = relations.find(relationId);
        if (relations.expireIfDue(relationId, now) > 0 && before.isPresent())
            appendFrameworkAudit(relationId, before.get().declaredByNodeId(), NodeCodes.AUDIT_EXPIRE, now);
    }

    private void appendActorAudit(UUID relationId, RelationActorResolver.RelationActor actor,
                                  String operation, OffsetDateTime now) {
        ObjectNode context = objectMapper.createObjectNode()
            .put("origin", "platform-authorized")
            .put("operation", operation)
            .put("authorizationBasis", "PLATFORM_ADMINISTRATOR");
        if (actor.clientId() != null) context.put("clientId", actor.clientId());
        if (actor.instanceNodeId() != null) context.put("instanceNodeId", actor.instanceNodeId().toString());
        try {
            audit.append(new NodeRelationAuditRepository.Event(
                UUID.randomUUID(), relationId, actor.kind(), actor.actorNodeId(),
                actor.declarerNodeId(), operation, NodeCodes.AUDIT_ALLOW,
                objectMapper.writeValueAsString(context), now));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot record platform relation mutation audit event", exception);
        }
    }

    private void appendFrameworkAudit(UUID relationId, UUID declaredByNodeId,
                                      String operation, OffsetDateTime now) {
        ObjectNode context = objectMapper.createObjectNode()
            .put("origin", "framework-internal")
            .put("operation", operation);
        try {
            audit.append(new NodeRelationAuditRepository.Event(
                UUID.randomUUID(), relationId, NodeCodes.ACTOR_FRAMEWORK, PlatformBootstrap.PLATFORM_NODE_ID,
                declaredByNodeId, operation, NodeCodes.AUDIT_ALLOW, objectMapper.writeValueAsString(context), now));
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot record relation mutation audit event", exception);
        }
    }

    private String writeAuditContext(RelationActorResolver.RelationActor actor,
                                     NodeRelationDtos.CreateRequest request, String declarerPolicy) {
        ObjectNode context = objectMapper.createObjectNode()
            .put("relationType", request.relationType())
            .put("sourceNodeId", request.sourceNodeId().toString())
            .put("targetNodeId", request.targetNodeId().toString())
            .put("declarerPolicy", declarerPolicy)
            .put("authorizationBasis", NodeCodes.ACTOR_FRAMEWORK.equals(actor.kind())
                ? "TRUSTED_FRAMEWORK_OPERATION"
                : actor.declarerNodeId().equals(request.sourceNodeId())
                    ? "AUTHENTICATED_SOURCE_OWNER" : "AUTHENTICATED_PLATFORM_OPERATION");
        if (actor.clientId() != null) context.put("clientId", actor.clientId());
        if (actor.instanceNodeId() != null) context.put("instanceNodeId", actor.instanceNodeId().toString());
        if (NodeCodes.ACTOR_FRAMEWORK.equals(actor.kind())) context.put("origin", "framework-internal");
        try { return objectMapper.writeValueAsString(context); }
        catch (Exception exception) {
            throw new IllegalStateException("Cannot serialize relation audit context", exception);
        }
    }

    private String writeAttributes(JsonNode attributes) {
        try { return objectMapper.writeValueAsString(attributes); }
        catch (Exception e) { throw new IllegalArgumentException("Cannot serialize relation attributes", e); }
    }

    private record RelationRule(Set<String> targetTypes, String cardinality,
                                String uniqueness, String declarerPolicy, boolean allowSelf, boolean acyclic,
                                JsonNode attributesSchema) {}
    private record NodePair(NodeDtos.NodeView source, NodeDtos.NodeView target) {}
    private void assertNotReservedPlatformAuthGrant(NodeRelationDtos.RelationView relation,
                                                    String operation) {
        if (NodeCodes.AUTH_GRANTS_ACTION.equals(relation.relationType())
            && PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID.equals(relation.sourceNodeId())
            && PlatformBootstrap.AUTH_NODE_ID.equals(relation.targetNodeId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Reserved Platform Administrator Auth grants cannot be " + operation);
        }
    }

}