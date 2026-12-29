package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.NodeRelationQueries.NodePair;
import io.framework.core.node.NodeRelationRules.RelationRule;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class NodeRelationService {

    private final NodeRelationRepository relations;

    private final NodeRepository nodes;

    private final ObjectMapper objectMapper;

    private final RelationActorResolver actorResolver;

    private final NodeRelationAuditRepository audit;

    public NodeRelationService(
            NodeRelationRepository relations,
            NodeRepository nodes,
            NodeTypeRepository types,
            ObjectMapper objectMapper,
            NodeSchemaValidator schemaValidator,
            Clock clock,
            RelationActorResolver actorResolver,
            NodeRelationAuditRepository audit) {
        this.relations = relations;
        this.nodes = nodes;
        this.objectMapper = objectMapper;
        this.actorResolver = actorResolver;
        this.audit = audit;
        this.rules = new NodeRelationRules(relations, objectMapper, schemaValidator);
        this.relationAudit = new NodeRelationAuditService(relations, objectMapper, audit);
        this.queries = new NodeRelationQueries(relations, nodes, types, clock);
    }

    @Transactional
    public NodeRelationDtos.RelationView create(
            NodeRelationDtos.CreateRequest request, AuthenticatedContext context) {
        RelationActorResolver.RelationActor actor = actorResolver.resolve(context);
        if (!actor.declarerNodeId().equals(request.declaredByNodeId())
                || !actor.declarerNodeId().equals(request.sourceNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "An authenticated principal may declare ordinary relations only from its own Node");
        queries.activeNode(actor.actorNodeId(), "Authenticated actor");
        return createInternal(request, false, actor, false);
    }

    @Transactional
    NodeRelationDtos.RelationView createHumanRoleMembership(
            NodeRelationDtos.CreateRequest request, UUID actorHumanNodeId) {
        if (!NodeCodes.AUTH_MEMBER_OF.equals(request.relationType())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Human role membership must use the platform-managed AUTH.MEMBER_OF relation");
        }
        var actorNode = queries.activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = queries.activeType(actorNode.typeId(), "Authenticated actor");
        if (!NodeCodes.NAMESPACE_SYS.equals(actorType.namespace())
                || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(actorType.code()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Platform membership mutation requires an authenticated HUMAN_IDENTITY actor");
        RelationActorResolver.RelationActor actor =
                new RelationActorResolver.RelationActor(
                        NodeCodes.ACTOR_HUMAN,
                        actorHumanNodeId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null);
        return createInternal(request, false, actor, true);
    }

    @Transactional
    void ensurePlatformAdministratorActionGrant(String actionId) {
        ensurePlatformAdministratorActionGrant(PlatformBootstrap.AUTH_NODE_ID, actionId);
    }

    @Transactional
    void ensurePlatformAdministratorActionGrant(UUID targetNodeId, String actionId) {
        if (targetNodeId == null || actionId == null || actionId.isBlank())
            throw new IllegalArgumentException(
                    "Platform action grant target and action ID are required");
        OffsetDateTime now = queries.now();
        relationAudit.expireDueAndAudit(now);
        var existingStatus =
                relations.findLatestActionGrantStatus(
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID, targetNodeId, actionId);
        if (existingStatus.isPresent()) {
            if (NodeRelationStatus.ACTIVE.matches(existingStatus.get())
                    && relations.hasEffectiveActionGrant(
                            PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                            targetNodeId,
                            actionId,
                            now)) return;
            throw new IllegalStateException(
                    "Reserved Platform Administrator action grant is not effective: "
                            + actionId
                            + " ("
                            + existingStatus.get()
                            + ")");
        }
        ObjectNode attributes = objectMapper.createObjectNode().put("actionId", actionId);
        createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                        NodeCodes.AUTH_GRANTS_ACTION,
                        targetNodeId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        attributes));
    }

    @Transactional
    NodeRelationDtos.RelationView createPlatformManaged(NodeRelationDtos.CreateRequest request) {
        if (!PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Platform-managed relations must be declared by the Platform Node");
        return createInternal(
                request,
                false,
                new RelationActorResolver.RelationActor(
                        NodeCodes.ACTOR_FRAMEWORK,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null),
                true);
    }

    /** Host first-party stores materialize PLATFORM_ONLY business edges (e.g. payment USES). */
    @Transactional
    public NodeRelationDtos.RelationView materializePlatformOnly(
            NodeRelationDtos.CreateRequest request) {
        return createPlatformManaged(request);
    }

    /**
     * Host first-party stores revoke a previously platform-materialized edge. Missing or
     * already-terminal relations succeed idempotently.
     */
    @Transactional
    public void revokePlatformManagedIfPresent(UUID id) {
        if (id == null) return;
        OffsetDateTime now = queries.now();
        relations.expireIfDue(id, now);
        var current = relations.findForUpdate(id);
        if (current.isEmpty()) return;
        var relation = current.get();
        if (!PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only platform-declared relations can be revoked by Host materialization");
        if (NodeRelationStatus.REVOKED.matches(relation.status())
                || NodeRelationStatus.EXPIRED.matches(relation.status())) return;
        if (!NodeRelationStatus.ACTIVE.matches(relation.status())
                && !NodeRelationStatus.SUSPENDED.matches(relation.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Relation cannot be revoked from status " + relation.status());
        if (relations.transition(
                        id,
                        relation.status(),
                        NodeRelationStatus.REVOKED.code(),
                        relation.revision(),
                        now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeRelation revision conflict");
        relationAudit.appendFrameworkAudit(
                id, relation.declaredByNodeId(), NodeCodes.AUDIT_REVOKE, now);
    }

    @Transactional
    NodeRelationDtos.RelationView createSystem(NodeRelationDtos.CreateRequest request) {
        if (!request.relationType().startsWith("SYS."))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Trusted system mutation is restricted to SYS relations");
        if (!PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "System relations must be declared by the Platform Node");
        return createInternal(
                request,
                true,
                new RelationActorResolver.RelationActor(
                        NodeCodes.ACTOR_FRAMEWORK,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null),
                true);
    }

    private NodeRelationDtos.RelationView createInternal(
            NodeRelationDtos.CreateRequest request,
            boolean trustedSystemCall,
            RelationActorResolver.RelationActor actor,
            boolean platformAuthorization) {
        OffsetDateTime now = queries.now();
        relationAudit.expireDueAndAudit(now);
        NodePair endpoints =
                queries.activeEndpoints(request.sourceNodeId(), request.targetNodeId());
        var source = endpoints.source();
        var target = endpoints.target();
        queries.activeNode(request.declaredByNodeId(), "Declarer");
        var sourceType = queries.activeType(source.typeId(), "Source");
        var targetType = queries.activeType(target.typeId(), "Target");
        boolean systemRelation = request.relationType().startsWith("SYS.");
        if (systemRelation && !NodeCodes.NAMESPACE_SYS.equals(sourceType.namespace()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "SYS relations require a SYS source NodeType");
        if (systemRelation
                && (!trustedSystemCall
                        || !PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId())))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "SYS relations can only be created by trusted Framework services");
        RelationRule rule = rules.findRule(sourceType.relationRules(), request.relationType());
        if (!NodeCodes.ACTOR_FRAMEWORK.equals(actor.kind())
                && !platformAuthorization
                && !NodeCodes.DECLARER_SOURCE_OWNER.equals(rule.declarerPolicy()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "This relation rule is restricted to platform declaration");
        rules.validateTargetType(rule, targetType);
        rules.validateAttributes(rule, request.attributes());
        if (request.sourceNodeId().equals(request.targetNodeId()) && !rule.allowSelf())
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "Self relations are not allowed");
        OffsetDateTime validFrom = request.validFrom() == null ? now : request.validFrom();
        rules.validateValidity(validFrom, request.validUntil(), now);
        String key = rules.uniquenessKey(request, sourceType.id(), rule.uniqueness());
        rules.lockInvariants(
                sourceType.id(),
                request.relationType(),
                request.sourceNodeId(),
                request.targetNodeId(),
                request.declaredByNodeId(),
                rule.uniqueness(),
                rule.acyclic(),
                request.attributes());
        if (relations.hasLiveKey(key, null, now))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "An equivalent live relation already exists");
        if (relations.hasCardinalityConflict(
                sourceType.id(),
                request.relationType(),
                request.sourceNodeId(),
                request.targetNodeId(),
                rule.cardinality(),
                null,
                now))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Relation cardinality would be exceeded");
        if (rule.acyclic()
                && relations.createsCycle(
                        sourceType.id(),
                        request.sourceNodeId(),
                        request.targetNodeId(),
                        request.relationType(),
                        now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Relation would create a cycle");
        UUID id = UUID.randomUUID();
        relations.insert(
                id,
                sourceType.id(),
                request,
                key,
                rules.writeAttributes(request.attributes()),
                rule.allowSelf(),
                validFrom,
                now);
        audit.append(
                new NodeRelationAuditRepository.Event(
                        UUID.randomUUID(),
                        id,
                        actor.kind(),
                        actor.actorNodeId(),
                        actor.declarerNodeId(),
                        NodeCodes.AUDIT_CREATE,
                        NodeCodes.AUDIT_ALLOW,
                        relationAudit.writeAuditContext(actor, request, rule.declarerPolicy()),
                        now));
        return queries.get(id, now);
    }

    @Transactional
    NodeRelationDtos.RelationView createAppActionGrant(
            NodeRelationDtos.CreateRequest request, UUID actorHumanNodeId) {
        if (!NodeCodes.APP_GRANTS_ACTION.equals(request.relationType())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "App action grants must use the platform-managed APP.GRANTS_ACTION relation");
        var actorNode = queries.activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = queries.activeType(actorNode.typeId(), "Authenticated actor");
        if (!PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(actorType.id()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "App action grant approval requires an authenticated HUMAN_IDENTITY actor");
        var appNode = queries.activeNode(request.sourceNodeId(), "App");
        var appType = queries.activeType(appNode.typeId(), "App");
        if (!PlatformBootstrap.APP_TYPE_ID.equals(appType.id()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "APP.GRANTS_ACTION source must be an APP Node");
        if (!request.attributes().path("actionId").isTextual()
                || !request.attributes().path("requestRelationId").isTextual())
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "App action grant must identify its action and originating request");
        return createInternal(
                request,
                false,
                new RelationActorResolver.RelationActor(
                        NodeCodes.ACTOR_HUMAN,
                        actorHumanNodeId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null),
                true);
    }

    @Transactional
    NodeRelationDtos.RelationView findAppActionRequestForUpdate(UUID requestId) {
        var relation =
                relations
                        .findForUpdate(requestId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "App action request not found"));
        UUID sourceTypeId =
                relations
                        .findSourceNodeTypeId(requestId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "App action request not found"));
        if (!NodeCodes.APP_REQUESTS_ACTION.equals(relation.relationType())
                || !PlatformBootstrap.APP_TYPE_ID.equals(sourceTypeId)
                || !relation.sourceNodeId().equals(relation.declaredByNodeId())
                || relation.attributes() == null
                || !relation.attributes().path("actionId").isTextual()
                || !relation.attributes().path("manifestVersion").isTextual())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "App action request not found");
        return queries.get(requestId, queries.now());
    }

    @Transactional
    NodeRelationDtos.RelationView rejectAppActionRequest(
            UUID requestId, long expectedRevision, UUID actorHumanNodeId) {
        var actorNode = queries.activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = queries.activeType(actorNode.typeId(), "Authenticated actor");
        if (!PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(actorType.id()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "App request rejection requires an authenticated HUMAN_IDENTITY actor");
        var current =
                relations
                        .findForUpdate(requestId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "App action request not found"));
        UUID sourceTypeId =
                relations
                        .findSourceNodeTypeId(requestId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "App action request not found"));
        if (!NodeCodes.APP_REQUESTS_ACTION.equals(current.relationType())
                || !PlatformBootstrap.APP_TYPE_ID.equals(sourceTypeId)
                || !current.sourceNodeId().equals(current.declaredByNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only an App-owned action request can be rejected through this operation");
        if (!NodeRelationStatus.ACTIVE.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only an active App action request can be rejected");
        OffsetDateTime now = queries.now();
        if (relations.transition(
                        requestId,
                        NodeRelationStatus.ACTIVE.code(),
                        NodeRelationStatus.REVOKED.code(),
                        expectedRevision,
                        now)
                == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "App request revision conflict");
        ObjectNode context =
                objectMapper
                        .createObjectNode()
                        .put("origin", "app-authorization-review")
                        .put("operation", "REJECT_REQUEST")
                        .put("authorizationBasis", "PLATFORM_ADMINISTRATOR_MEMBERSHIP")
                        .put("relationType", NodeCodes.APP_REQUESTS_ACTION);
        try {
            audit.append(
                    new NodeRelationAuditRepository.Event(
                            UUID.randomUUID(),
                            requestId,
                            NodeCodes.ACTOR_HUMAN,
                            actorHumanNodeId,
                            PlatformBootstrap.PLATFORM_NODE_ID,
                            NodeCodes.AUDIT_REVOKE,
                            NodeCodes.AUDIT_ALLOW,
                            rules.writeAttributes(context),
                            now));
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Cannot record App request rejection audit", exception);
        }
        return queries.get(requestId, now);
    }

    @Transactional
    NodeRelationDtos.RelationView revokeAppActionGrant(
            UUID grantId, long expectedRevision, UUID actorHumanNodeId) {
        var actorNode = queries.activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = queries.activeType(actorNode.typeId(), "Authenticated actor");
        if (!PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(actorType.id()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "App action grant revocation requires an authenticated HUMAN_IDENTITY actor");
        var grant =
                relations
                        .findForUpdate(grantId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "App action grant not found"));
        UUID appTypeId =
                relations
                        .findSourceNodeTypeId(grantId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "App action grant not found"));
        requirePlatformAppGrant(grant, appTypeId);
        if (!NodeRelationStatus.ACTIVE.matches(grant.status())
                && !NodeRelationStatus.SUSPENDED.matches(grant.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Revoked or expired App action grants are immutable");
        final UUID requestId;
        try {
            requestId = UUID.fromString(grant.attributes().path("requestRelationId").asText());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "App action grant has invalid request provenance");
        }
        var request =
                relations
                        .findForUpdate(requestId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT,
                                                "App action grant request provenance is missing"));
        UUID requestTypeId =
                relations
                        .findSourceNodeTypeId(requestId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT,
                                                "App action grant request provenance is missing"));
        requireMatchingAppRequest(request, requestTypeId, grant);
        OffsetDateTime now = queries.now();
        if (relations.transition(
                        grantId,
                        grant.status(),
                        NodeRelationStatus.REVOKED.code(),
                        expectedRevision,
                        now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "App action grant revision conflict");
        if (NodeRelationStatus.ACTIVE.matches(request.status())
                || NodeRelationStatus.SUSPENDED.matches(request.status())) {
            if (relations.transition(
                            requestId,
                            request.status(),
                            NodeRelationStatus.REVOKED.code(),
                            request.revision(),
                            now)
                    == 0)
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "App action request revision conflict");
        }
        ObjectNode context =
                objectMapper
                        .createObjectNode()
                        .put("origin", "app-authorization-review")
                        .put("authorizationBasis", "PLATFORM_ADMINISTRATOR_MEMBERSHIP")
                        .put("actionId", grant.attributes().path("actionId").asText())
                        .put("requestRelationId", requestId.toString());
        ObjectNode grantAuditContext =
                context.deepCopy().put("operation", "REVOKE_APP_ACTION_GRANT");
        ObjectNode requestAuditContext =
                context.deepCopy().put("operation", "CLOSE_AFTER_GRANT_REVOCATION");
        try {
            audit.append(
                    new NodeRelationAuditRepository.Event(
                            UUID.randomUUID(),
                            grantId,
                            NodeCodes.ACTOR_HUMAN,
                            actorHumanNodeId,
                            PlatformBootstrap.PLATFORM_NODE_ID,
                            NodeCodes.AUDIT_REVOKE,
                            NodeCodes.AUDIT_ALLOW,
                            rules.writeAttributes(grantAuditContext),
                            now));
            audit.append(
                    new NodeRelationAuditRepository.Event(
                            UUID.randomUUID(),
                            requestId,
                            NodeCodes.ACTOR_HUMAN,
                            actorHumanNodeId,
                            PlatformBootstrap.PLATFORM_NODE_ID,
                            NodeCodes.AUDIT_REVOKE,
                            NodeCodes.AUDIT_ALLOW,
                            rules.writeAttributes(requestAuditContext),
                            now));
        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "Cannot record App action grant revocation audit", exception);
        }
        return queries.get(grantId, now);
    }

    @Transactional
    NodeRelationDtos.RelationView createHumanRoleActionGrant(
            NodeRelationDtos.CreateRequest request, UUID actorHumanNodeId) {
        if (!NodeCodes.AUTH_GRANTS_ACTION.equals(request.relationType())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(request.declaredByNodeId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Human role action grants must use the platform-managed AUTH.GRANTS_ACTION relation");
        }
        var actorNode = queries.activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = queries.activeType(actorNode.typeId(), "Authenticated actor");
        if (!NodeCodes.NAMESPACE_SYS.equals(actorType.namespace())
                || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(actorType.code()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Role grant mutation requires an authenticated HUMAN_IDENTITY actor");
        var sourceNode = queries.activeNode(request.sourceNodeId(), "Role");
        var sourceType = queries.activeType(sourceNode.typeId(), "Role");
        if (!PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(sourceType.id()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "AUTH.GRANTS_ACTION source must be an AUTH_ROLE Node");
        return createInternal(
                request,
                false,
                new RelationActorResolver.RelationActor(
                        NodeCodes.ACTOR_HUMAN,
                        actorHumanNodeId,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null),
                true);
    }

    @Transactional
    NodeRelationDtos.RelationView getHumanRoleActionGrant(UUID id) {
        var relation =
                relations
                        .find(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Role action grant not found"));
        UUID sourceTypeId =
                relations
                        .findSourceNodeTypeId(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Role action grant not found"));
        var source =
                nodes.findForShare(relation.sourceNodeId())
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Grant role Node not found"));
        if (!NodeCodes.AUTH_GRANTS_ACTION.equals(relation.relationType())
                || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(sourceTypeId)
                || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(source.typeId())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId())
                || relation.attributes() == null
                || !relation.attributes().path("actionId").isTextual()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "HUMAN role action grant not found");
        }
        return queries.get(id, queries.now());
    }

    @Transactional
    NodeRelationDtos.RelationView revokeHumanRoleActionGrant(
            UUID id, long expectedRevision, UUID actorHumanNodeId) {
        var actorNode = queries.activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = queries.activeType(actorNode.typeId(), "Authenticated actor");
        if (!NodeCodes.NAMESPACE_SYS.equals(actorType.namespace())
                || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(actorType.code()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Role grant mutation requires an authenticated HUMAN_IDENTITY actor");
        OffsetDateTime now = queries.now();
        var current =
                relations
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Role action grant not found"));
        UUID sourceTypeId =
                relations
                        .findSourceNodeTypeId(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Role action grant not found"));
        if (!NodeCodes.AUTH_GRANTS_ACTION.equals(current.relationType())
                || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(sourceTypeId)
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(current.declaredByNodeId())
                || current.attributes() == null
                || !current.attributes().path("actionId").isTextual())
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only platform-managed HUMAN role action grants can use this transition");
        assertNotReservedPlatformAuthGrant(current, "revoked");
        if (!NodeRelationStatus.ACTIVE.matches(current.status())
                && !NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Revoked or expired role action grants are immutable");
        if (relations.transition(
                        id,
                        current.status(),
                        NodeRelationStatus.REVOKED.code(),
                        expectedRevision,
                        now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeRelation revision conflict");
        ObjectNode context =
                objectMapper
                        .createObjectNode()
                        .put("origin", "auth-role-management")
                        .put("authorizationBasis", "PLATFORM_ADMINISTRATOR_MEMBERSHIP")
                        .put("relationType", NodeCodes.AUTH_GRANTS_ACTION)
                        .put("actionId", current.attributes().path("actionId").asText());
        try {
            audit.append(
                    new NodeRelationAuditRepository.Event(
                            UUID.randomUUID(),
                            id,
                            NodeCodes.ACTOR_HUMAN,
                            actorHumanNodeId,
                            PlatformBootstrap.PLATFORM_NODE_ID,
                            NodeCodes.AUDIT_REVOKE,
                            NodeCodes.AUDIT_ALLOW,
                            objectMapper.writeValueAsString(context),
                            now));
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Cannot record role action grant revocation audit", exception);
        }
        return queries.get(id, now);
    }

    // Endpoint FOR SHARE locks keep the relation's Node type/status checks stable during this read.
    @Transactional
    NodeRelationDtos.RelationView getHumanRoleMembership(UUID id) {
        var relation =
                relations
                        .find(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Role membership not found"));
        UUID sourceTypeId =
                relations
                        .findSourceNodeTypeId(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Role membership not found"));
        var source =
                nodes.findForShare(relation.sourceNodeId())
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Membership HUMAN Node not found"));
        var target =
                nodes.findForShare(relation.targetNodeId())
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Membership role Node not found"));
        if (!NodeCodes.AUTH_MEMBER_OF.equals(relation.relationType())
                || !PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(sourceTypeId)
                || !PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(source.typeId())
                || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(target.typeId())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(relation.declaredByNodeId())) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "HUMAN role membership not found");
        }
        return queries.get(id, queries.now());
    }

    @Transactional
    public NodeRelationDtos.RelationView get(UUID id) {
        return queries.get(id);
    }

    @Transactional
    NodeRelationDtos.RelationView update(UUID id, NodeRelationDtos.UpdateRequest request) {
        OffsetDateTime now = queries.now();
        relationAudit.expireIfDueAndAudit(id, now);
        var current =
                relations
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        assertNotReservedPlatformAuthGrant(current, "updated");
        if (!NodeRelationStatus.ACTIVE.matches(current.status())
                && !NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Terminal relations cannot be updated");
        rules.validateValidity(current.validFrom(), request.validUntil(), now);
        if (relations.updateValidity(id, request.validUntil(), request.expectedRevision(), now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeRelation revision conflict");
        relationAudit.appendFrameworkAudit(
                id, current.declaredByNodeId(), NodeCodes.AUDIT_UPDATE_VALIDITY, now);
        return queries.get(id, now);
    }

    @Transactional
    NodeRelationDtos.RelationView suspend(UUID id, long expectedRevision) {
        OffsetDateTime now = queries.now();
        relations.expireIfDue(id, now);
        var current =
                relations
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        assertNotReservedPlatformAuthGrant(current, "suspended");
        if (!NodeRelationStatus.ACTIVE.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only active relations can be suspended");
        if (relations.transition(
                        id,
                        NodeRelationStatus.ACTIVE.code(),
                        NodeRelationStatus.SUSPENDED.code(),
                        expectedRevision,
                        now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeRelation revision conflict");
        relationAudit.appendFrameworkAudit(
                id, current.declaredByNodeId(), NodeCodes.AUDIT_SUSPEND, now);
        return queries.get(id, now);
    }

    @Transactional
    NodeRelationDtos.RelationView activate(UUID id, long expectedRevision) {
        OffsetDateTime now = queries.now();
        UUID sourceNodeTypeId =
                relations
                        .findSourceNodeTypeId(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        var sourceType = queries.activeType(sourceNodeTypeId, "Source");
        relations.expireIfDue(id, now);
        var current =
                relations
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        assertNotReservedPlatformAuthGrant(current, "reactivated");
        if (!NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only suspended relations can be reactivated");
        NodePair endpoints =
                queries.activeEndpoints(current.sourceNodeId(), current.targetNodeId());
        if (!sourceType.id().equals(endpoints.source().typeId()))
            throw new IllegalStateException(
                    "Relation source NodeType snapshot does not match its source Node");
        var targetType = queries.activeType(endpoints.target().typeId(), "Target");
        RelationRule rule = rules.findRule(sourceType.relationRules(), current.relationType());
        rules.validateTargetType(rule, targetType);
        rules.validateAttributes(rule, current.attributes());
        if (current.sourceNodeId().equals(current.targetNodeId()) && !rule.allowSelf())
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Current relation violates the self-edge policy");
        rules.lockInvariants(
                sourceType.id(),
                current.relationType(),
                current.sourceNodeId(),
                current.targetNodeId(),
                current.declaredByNodeId(),
                rule.uniqueness(),
                rule.acyclic(),
                current.attributes());
        if (relations.hasLiveKey(current.uniquenessKey().toString(), id, now))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Relation uniqueness key is already in use");
        if (relations.hasCardinalityConflict(
                sourceType.id(),
                current.relationType(),
                current.sourceNodeId(),
                current.targetNodeId(),
                rule.cardinality(),
                id,
                now))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Relation cardinality would be exceeded");
        if (rule.acyclic()
                && relations.createsCycle(
                        sourceType.id(),
                        current.sourceNodeId(),
                        current.targetNodeId(),
                        current.relationType(),
                        now))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Relation would create a cycle");
        if (relations.transition(
                        id,
                        NodeRelationStatus.SUSPENDED.code(),
                        NodeRelationStatus.ACTIVE.code(),
                        expectedRevision,
                        now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeRelation revision conflict");
        relationAudit.appendFrameworkAudit(
                id, current.declaredByNodeId(), NodeCodes.AUDIT_ACTIVATE, now);
        return queries.get(id, now);
    }

    @Transactional
    NodeRelationDtos.RelationView revokeHumanRoleMembership(
            UUID id, long expectedRevision, UUID actorHumanNodeId) {
        var actorNode = queries.activeNode(actorHumanNodeId, "Authenticated actor");
        var actorType = queries.activeType(actorNode.typeId(), "Authenticated actor");
        if (!NodeCodes.NAMESPACE_SYS.equals(actorType.namespace())
                || !NodeCodes.TYPE_HUMAN_IDENTITY.equals(actorType.code()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Platform membership mutation requires an authenticated HUMAN_IDENTITY actor");
        OffsetDateTime now = queries.now();
        var current =
                relations
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        UUID sourceTypeId =
                relations
                        .findSourceNodeTypeId(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        var sourceType = queries.activeType(sourceTypeId, "Source");
        var targetNode =
                nodes.findForShare(current.targetNodeId())
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "Membership role Node not found"));
        if (!NodeCodes.AUTH_MEMBER_OF.equals(current.relationType())
                || !PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID.equals(sourceType.id())
                || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(targetNode.typeId())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(current.declaredByNodeId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only platform-managed HUMAN role memberships can use this transition");
        }
        if (!NodeRelationStatus.ACTIVE.matches(current.status())
                && !NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Revoked or expired memberships are immutable");
        if (relations.transition(
                        id,
                        current.status(),
                        NodeRelationStatus.REVOKED.code(),
                        expectedRevision,
                        now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeRelation revision conflict");
        ObjectNode context =
                objectMapper
                        .createObjectNode()
                        .put("origin", "auth-role-management")
                        .put("authorizationBasis", "AUTHENTICATED_PLATFORM_OPERATION")
                        .put("relationType", NodeCodes.AUTH_MEMBER_OF);
        try {
            audit.append(
                    new NodeRelationAuditRepository.Event(
                            UUID.randomUUID(),
                            id,
                            NodeCodes.ACTOR_HUMAN,
                            actorHumanNodeId,
                            PlatformBootstrap.PLATFORM_NODE_ID,
                            NodeCodes.AUDIT_REVOKE,
                            NodeCodes.AUDIT_ALLOW,
                            objectMapper.writeValueAsString(context),
                            now));
        } catch (Exception exception) {
            throw new IllegalStateException(
                    "Cannot record role membership revocation audit", exception);
        }
        return queries.get(id, now);
    }

    @Transactional
    void revoke(UUID id, long expectedRevision) {
        OffsetDateTime now = queries.now();
        relations.expireIfDue(id, now);
        var current =
                relations
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        if (!NodeRelationStatus.ACTIVE.matches(current.status())
                && !NodeRelationStatus.SUSPENDED.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Revoked or expired relations are immutable");
        if (relations.transition(
                        id,
                        current.status(),
                        NodeRelationStatus.REVOKED.code(),
                        expectedRevision,
                        now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeRelation revision conflict");
        relationAudit.appendFrameworkAudit(
                id, current.declaredByNodeId(), NodeCodes.AUDIT_REVOKE, now);
    }

    @Transactional
    NodeRelationDtos.RelationView createPlatformAuthorized(
            NodeRelationDtos.CreateRequest request, AuthenticatedContext context) {
        RelationActorResolver.RelationActor actor = actorResolver.resolve(context);
        if (!NodeCodes.ACTOR_HUMAN.equals(actor.kind()))
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A HUMAN principal is required for platform-authorized relation creation");
        return createInternal(request, false, actor, true);
    }

    @Transactional
    NodeRelationDtos.RelationView revokePlatformAuthorized(
            UUID id,
            long expectedRevision,
            String requiredRelationType,
            UUID requiredSourceTypeId,
            UUID requiredTargetNodeId,
            AuthenticatedContext context) {
        RelationActorResolver.RelationActor actor = actorResolver.resolve(context);
        if (!NodeCodes.ACTOR_HUMAN.equals(actor.kind()))
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A HUMAN principal is required for platform-authorized relation revocation");
        OffsetDateTime now = queries.now();
        relationAudit.expireIfDueAndAudit(id, now);
        var current =
                relations
                        .findForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "NodeRelation not found"));
        var source =
                nodes.findForShare(current.sourceNodeId())
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND,
                                                "NodeRelation source Node not found"));
        if (!requiredRelationType.equals(current.relationType())
                || !requiredSourceTypeId.equals(source.typeId())
                || !requiredTargetNodeId.equals(current.targetNodeId())
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(current.declaredByNodeId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Platform relation not found");
        }
        if (!NodeRelationStatus.ACTIVE.matches(current.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only active platform relations can be revoked");
        if (relations.transition(
                        id,
                        NodeRelationStatus.ACTIVE.code(),
                        NodeRelationStatus.REVOKED.code(),
                        expectedRevision,
                        now)
                == 0)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "NodeRelation revision conflict");
        relationAudit.appendActorAudit(id, actor, NodeCodes.AUDIT_REVOKE, now);
        return relations
                .find(id)
                .orElseThrow(() -> new IllegalStateException("Revoked NodeRelation disappeared"));
    }

    @Transactional
    public NodeRelationDtos.PageView list(
            UUID sourceId, UUID targetId, String relationType, String status, int page, int size) {
        return queries.list(sourceId, targetId, relationType, status, page, size);
    }

    @Transactional(readOnly = true)
    public NodeRelationDtos.PageView listPendingAppActionRequests(
            UUID appNodeId, int page, int size) {
        return queries.listPendingAppActionRequests(appNodeId, page, size);
    }

    @Transactional
    public void expireDueRelations() {
        relationAudit.expireDueAndAudit(queries.now());
    }

    private void assertNotReservedPlatformAuthGrant(
            NodeRelationDtos.RelationView relation, String operation) {
        if (NodeCodes.AUTH_GRANTS_ACTION.equals(relation.relationType())
                && PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID.equals(relation.sourceNodeId())
                && PlatformBootstrap.AUTH_NODE_ID.equals(relation.targetNodeId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Reserved Platform Administrator Auth grants cannot be " + operation);
        }
    }

    private final NodeRelationRules rules;

    private final NodeRelationAuditService relationAudit;

    private final NodeRelationQueries queries;

    private void requirePlatformAppGrant(NodeRelationDtos.RelationView grant, UUID appTypeId) {
        if (!NodeCodes.APP_GRANTS_ACTION.equals(grant.relationType())
                || !PlatformBootstrap.APP_TYPE_ID.equals(appTypeId)
                || !PlatformBootstrap.PLATFORM_NODE_ID.equals(grant.declaredByNodeId())
                || grant.attributes() == null
                || !grant.attributes().path("actionId").isTextual()
                || !grant.attributes().path("requestRelationId").isTextual())
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only platform-managed App action grants can use this transition");
    }

    private void requireMatchingAppRequest(
            NodeRelationDtos.RelationView request,
            UUID requestTypeId,
            NodeRelationDtos.RelationView grant) {
        if (!NodeCodes.APP_REQUESTS_ACTION.equals(request.relationType())
                || !PlatformBootstrap.APP_TYPE_ID.equals(requestTypeId)
                || !request.sourceNodeId().equals(grant.sourceNodeId())
                || !request.targetNodeId().equals(grant.targetNodeId())
                || !request.sourceNodeId().equals(request.declaredByNodeId())
                || request.attributes() == null
                || !grant.attributes()
                        .path("actionId")
                        .asText()
                        .equals(request.attributes().path("actionId").asText()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "App action grant request provenance does not match the grant");
    }
}
