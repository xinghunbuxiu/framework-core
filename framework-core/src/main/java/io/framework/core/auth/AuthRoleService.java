package io.framework.core.auth;

import io.framework.api.security.AuthenticatedContext;
import io.framework.api.node.NodeManifest;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeRelationDtos;
import io.framework.core.node.PlatformBootstrap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Owns durable HUMAN role membership and exact-action grants.
 *
 * This service is an internal policy-management component. It deliberately
 * exposes no HTTP endpoint; callers must be reached through an Auth-protected
 * administrative Node entry.
 */
@Service
public class AuthRoleService {
    private static final Pattern ACTION_PATTERN =
        Pattern.compile("[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+");

    private final JdbcTemplate jdbc;
    private final NodeService nodes;
    private final GateRegistry gate;
    private final AuthRoleRelationStore membershipRelations;
    private final Clock clock;

    public AuthRoleService(JdbcTemplate jdbc, NodeService nodes, GateRegistry gate,
                           AuthRoleRelationStore membershipRelations, Clock clock) {
        this.jdbc = jdbc;
        this.nodes = nodes;
        this.gate = gate;
        this.membershipRelations = membershipRelations;
        this.clock = clock;
    }

    @Transactional
    public UUID createRole(String name, String description, AuthenticatedContext actorContext) {
        UUID actorHumanNodeId = requireHumanActor(actorContext);
        if (name == null || name.isBlank() || name.length() > 200)
            throw new IllegalArgumentException("Role name must contain 1 to 200 characters");
        NodeDtos.NodeView role = nodes.create(new NodeDtos.CreateRequest(
            PlatformBootstrap.AUTH_ROLE_TYPE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID,
            name.trim(), description));
        int activated = jdbc.update("""
            UPDATE fw_node
            SET status='ACTIVE', revision=revision+1, updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND type_id=? AND status='PENDING'
            """, role.id(), PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        if (activated != 1) throw new IllegalStateException("Could not activate authorization role Node");
        return role.id();
    }

    @Transactional
    public Membership assignRole(UUID humanNodeId, UUID roleNodeId, AuthenticatedContext actorContext,
                                 OffsetDateTime validUntil) {
        UUID actorHumanNodeId = requireHumanActor(actorContext);
        requireActiveHuman(humanNodeId);
        requireActiveRole(roleNodeId);
        validateExpiry(validUntil);
        NodeRelationDtos.RelationView relation = membershipRelations.createMembership(
            humanNodeId, roleNodeId, actorHumanNodeId, validUntil);
        return membership(relation.id());
    }

    @Transactional
    public Permission grantAction(UUID roleNodeId, String action, AuthenticatedContext actorContext,
                                  OffsetDateTime validUntil) {
        UUID actorHumanNodeId = requireHumanActor(actorContext);
        requireActiveRole(roleNodeId);
        if (action == null || !ACTION_PATTERN.matcher(action).matches())
            throw new IllegalArgumentException("Invalid action identifier");
        GateRegistry.RegisteredEntry entry = gate.find(action);
        if (entry == null)
            throw new IllegalArgumentException("Action is not registered in Gate: " + action);
        if (entry.declaration().humanAuthentication() != NodeManifest.Requirement.REQUIRED
            || entry.declaration().authorization() != NodeManifest.Requirement.REQUIRED)
            throw new IllegalArgumentException(
                "Role grants are valid only for actions requiring HUMAN authentication and Framework authorization");
        validateExpiry(validUntil);
        NodeRelationDtos.RelationView relation = membershipRelations.createActionGrant(
            roleNodeId, entry.nodeId(), action, actorHumanNodeId, validUntil);
        return permission(relation.id());
    }

    @Transactional
    public Membership revokeMembership(UUID membershipId, long expectedRevision,
                                       AuthenticatedContext actorContext) {
        UUID actorHumanNodeId = requireHumanActor(actorContext);
        try {
            membershipRelations.revokeMembership(membershipId, expectedRevision, actorHumanNodeId);
        } catch (org.springframework.web.server.ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 409)
                throw new AuthRoleConflictException("Role membership state or revision conflict");
            throw exception;
        }
        return membership(membershipId);
    }

    @Transactional
    public Permission revokeAction(UUID permissionId, long expectedRevision,
                                   AuthenticatedContext actorContext) {
        UUID actorHumanNodeId = requireHumanActor(actorContext);
        try {
            membershipRelations.revokeActionGrant(permissionId, expectedRevision, actorHumanNodeId);
        } catch (org.springframework.web.server.ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 409)
                throw new AuthRoleConflictException("Role action grant state or revision conflict");
            throw exception;
        }
        return permission(permissionId);
    }

    @Transactional(readOnly = true)
    public Membership membership(UUID id) {
        try {
            NodeRelationDtos.RelationView relation = membershipRelations.findMembership(id);
            return new Membership(
                relation.id(),
                relation.sourceNodeId(),
                relation.targetNodeId(),
                relation.status(),
                relation.revision(),
                relation.validFrom(),
                relation.validUntil(),
                membershipRelations.findGrantor(id),
                membershipRelations.findTerminalAt(id)
            );
        } catch (org.springframework.web.server.ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 404)
                throw new IllegalArgumentException("Role membership not found: " + id, exception);
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public Permission permission(UUID id) {
        try {
            NodeRelationDtos.RelationView relation = membershipRelations.findActionGrant(id);
            return new Permission(
                relation.id(),
                relation.sourceNodeId(),
                relation.attributes().path("actionId").asText(),
                relation.status(),
                relation.revision(),
                relation.validFrom(),
                relation.validUntil(),
                membershipRelations.findActionGrantor(id),
                membershipRelations.findActionGrantTerminalAt(id)
            );
        } catch (org.springframework.web.server.ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 404)
                throw new IllegalArgumentException("Role permission not found: " + id, exception);
            throw exception;
        }
    }

    private UUID requireHumanActor(AuthenticatedContext context) {
        if (context == null || context.humanNodeId() == null
            || context.serviceNodeId() != null || context.clientId() != null)
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNAUTHORIZED,
                "A single HUMAN-authenticated Framework context is required for role administration");
        UUID humanNodeId = context.humanNodeId();
        requireActiveHuman(humanNodeId);
        OffsetDateTime now = OffsetDateTime.now(clock);
        Integer administratorMemberships = jdbc.queryForObject("""
            SELECT count(*)
            FROM fw_node_relation
            WHERE source_node_id=?
              AND target_node_id=?
              AND declared_by_node_id=?
              AND relation_type='AUTH.MEMBER_OF'
              AND status='ACTIVE'
              AND (valid_from IS NULL OR valid_from<=?)
              AND (valid_until IS NULL OR valid_until>?)
            """, Integer.class, humanNodeId,
            PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, now, now);
        if (administratorMemberships == null || administratorMemberships != 1)
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.FORBIDDEN,
                "Platform Administrator membership is required for role administration");
        return humanNodeId;
    }

    private void requireActiveHuman(UUID nodeId) {
        Integer count = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node
            WHERE id=? AND type_id=? AND status='ACTIVE'
            """, Integer.class, nodeId, PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        if (count == null || count != 1)
            throw new IllegalArgumentException("Active HUMAN identity is required: " + nodeId);
    }

    private void requireActiveRole(UUID nodeId) {
        Integer count = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node
            WHERE id=? AND type_id=? AND status='ACTIVE'
            """, Integer.class, nodeId, PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        if (count == null || count != 1)
            throw new IllegalArgumentException("Active authorization role is required: " + nodeId);
    }

    private void validateExpiry(OffsetDateTime validUntil) {
        if (validUntil != null && !validUntil.isAfter(OffsetDateTime.now(clock)))
            throw new IllegalArgumentException("validUntil must be in the future");
    }

    public record Membership(UUID id, UUID humanNodeId, UUID roleNodeId, String status,
                             long revision, OffsetDateTime validFrom, OffsetDateTime validUntil,
                             UUID grantedByHumanNodeId, OffsetDateTime revokedAt) {}

    public record Permission(UUID id, UUID roleNodeId, String action, String status,
                             long revision, OffsetDateTime validFrom, OffsetDateTime validUntil,
                             UUID grantedByHumanNodeId, OffsetDateTime revokedAt) {}

    public static class AuthRoleConflictException extends RuntimeException {
        public AuthRoleConflictException(String message) { super(message); }
    }
}
