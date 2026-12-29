package io.framework.core.authorization.role;

import static org.jooq.impl.DSL.selectOne;

import io.framework.api.node.NodeManifest;
import io.framework.api.node.NodeStatus;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.jooq.Tables;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeRelationDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns durable HUMAN role membership and exact-action grants.
 *
 * <p>This service is an internal policy-management component. It deliberately exposes no HTTP
 * endpoint; callers must be reached through an Auth-protected administrative Node entry.
 */
@Service
public class AuthRoleService {
    private static final Pattern ACTION_PATTERN =
            Pattern.compile("[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+");

    private final DSLContext dsl;
    private final NodeService nodes;
    private final GateRegistry gate;
    private final AuthRoleRelationStore roleRelations;
    private final Clock clock;
    private final PlatformAdministratorGuard administratorGuard;

    public AuthRoleService(
            DSLContext dsl,
            NodeService nodes,
            GateRegistry gate,
            AuthRoleRelationStore roleRelations,
            Clock clock,
            PlatformAdministratorGuard administratorGuard) {
        this.dsl = dsl;
        this.nodes = nodes;
        this.gate = gate;
        this.roleRelations = roleRelations;
        this.clock = clock;
        this.administratorGuard = administratorGuard;
    }

    @Transactional
    public UUID createRole(String name, String description, AuthenticatedContext actorContext) {
        administratorGuard.requireHumanAdministrator(actorContext);
        if (name == null || name.isBlank() || name.length() > 200)
            throw new IllegalArgumentException("Role name must contain 1 to 200 characters");
        NodeDtos.NodeView role =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                name.trim(),
                                description));
        return nodes.activatePending(role.id(), role.revision()).id();
    }

    @Transactional
    public Membership assignRole(
            UUID humanNodeId,
            UUID roleNodeId,
            AuthenticatedContext actorContext,
            OffsetDateTime validUntil) {
        administratorGuard.lockPlatformAdministratorRole();
        UUID actorHumanNodeId = administratorGuard.requireHumanAdministrator(actorContext);
        requireActiveHuman(humanNodeId);
        requireActiveRole(roleNodeId);
        if (PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID.equals(roleNodeId)
                && validUntil != null)
            throw new IllegalArgumentException(
                    "Platform Administrator membership must be permanent");
        validateExpiry(validUntil);
        NodeRelationDtos.RelationView relation =
                roleRelations.createMembership(
                        humanNodeId, roleNodeId, actorHumanNodeId, validUntil);
        return membership(relation.id());
    }

    @Transactional
    public Permission grantAction(
            UUID roleNodeId,
            String action,
            AuthenticatedContext actorContext,
            OffsetDateTime validUntil) {
        UUID actorHumanNodeId = administratorGuard.requireHumanAdministrator(actorContext);
        requireActiveRole(roleNodeId);
        if (action == null || !ACTION_PATTERN.matcher(action).matches())
            throw new IllegalArgumentException("Invalid action identifier");
        GateRegistry.RegisteredEntry entry = gate.find(action);
        if (entry == null)
            throw new IllegalArgumentException("Action is not registered in Gate: " + action);
        if (isPlatformOwnedAdminTarget(entry.nodeId())
                && !PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID.equals(roleNodeId)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN,
                    "Platform-owned actions may only be granted to Platform Administrator");
        }
        if (entry.declaration().humanAuthentication() != NodeManifest.Requirement.REQUIRED
                || entry.declaration().authorization() != NodeManifest.Requirement.REQUIRED)
            throw new IllegalArgumentException(
                    "Role grants are valid only for actions requiring HUMAN authentication and Framework authorization");
        validateExpiry(validUntil);
        NodeRelationDtos.RelationView relation =
                roleRelations.createActionGrant(
                        roleNodeId, entry.nodeId(), action, actorHumanNodeId, validUntil);
        return permission(relation.id());
    }

    @Transactional
    public Membership revokeMembership(
            UUID membershipId, long expectedRevision, AuthenticatedContext actorContext) {
        administratorGuard.lockPlatformAdministratorRole();
        UUID actorHumanNodeId = administratorGuard.requireHumanAdministrator(actorContext);
        NodeRelationDtos.RelationView current = roleRelations.findMembership(membershipId);
        if (PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID.equals(current.targetNodeId())
                && !administratorGuard.hasPermanentAdministratorMembershipExcluding(membershipId)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "The last permanent Platform Administrator membership cannot be revoked");
        }
        try {
            roleRelations.revokeMembership(membershipId, expectedRevision, actorHumanNodeId);
        } catch (org.springframework.web.server.ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 409)
                throw new AuthRoleConflictException("Role membership state or revision conflict");
            throw exception;
        }
        return membership(membershipId);
    }

    @Transactional
    public Permission revokeAction(
            UUID permissionId, long expectedRevision, AuthenticatedContext actorContext) {
        UUID actorHumanNodeId = administratorGuard.requireHumanAdministrator(actorContext);
        try {
            roleRelations.revokeActionGrant(permissionId, expectedRevision, actorHumanNodeId);
        } catch (org.springframework.web.server.ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 409)
                throw new AuthRoleConflictException("Role action grant state or revision conflict");
            throw exception;
        }
        return permission(permissionId);
    }

    // The relation reader locks endpoint Nodes with SELECT FOR SHARE; this path must not join a
    // read-only transaction.
    @Transactional
    public Membership getMembership(UUID id, AuthenticatedContext actorContext) {
        administratorGuard.requireHumanAdministrator(actorContext);
        return membership(id);
    }

    private Membership membership(UUID id) {
        try {
            NodeRelationDtos.RelationView relation = roleRelations.findMembership(id);
            return new Membership(
                    relation.id(),
                    relation.sourceNodeId(),
                    relation.targetNodeId(),
                    relation.status(),
                    relation.revision(),
                    relation.validFrom(),
                    relation.validUntil(),
                    roleRelations.findGrantor(id),
                    roleRelations.findTerminalAt(id));
        } catch (org.springframework.web.server.ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 404)
                throw new IllegalArgumentException("Role membership not found: " + id, exception);
            throw exception;
        }
    }

    // The relation reader locks endpoint Nodes with SELECT FOR SHARE; this path must not join a
    // read-only transaction.
    @Transactional
    public Permission getPermission(UUID id, AuthenticatedContext actorContext) {
        administratorGuard.requireHumanAdministrator(actorContext);
        return permission(id);
    }

    private Permission permission(UUID id) {
        try {
            NodeRelationDtos.RelationView relation = roleRelations.findActionGrant(id);
            return new Permission(
                    relation.id(),
                    relation.sourceNodeId(),
                    relation.attributes().path("actionId").asText(),
                    relation.status(),
                    relation.revision(),
                    relation.validFrom(),
                    relation.validUntil(),
                    roleRelations.findActionGrantor(id),
                    roleRelations.findActionGrantTerminalAt(id));
        } catch (org.springframework.web.server.ResponseStatusException exception) {
            if (exception.getStatusCode().value() == 404)
                throw new IllegalArgumentException("Role permission not found: " + id, exception);
            throw exception;
        }
    }

    private void requireActiveHuman(UUID nodeId) {
        if (!dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE)
                        .where(
                                Tables.FW_NODE
                                        .ID
                                        .eq(nodeId)
                                        .and(
                                                Tables.FW_NODE.TYPE_ID.eq(
                                                        PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                                        .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code())))))
            throw new IllegalArgumentException("Active HUMAN identity is required: " + nodeId);
    }

    private void requireActiveRole(UUID nodeId) {
        if (!dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE)
                        .where(
                                Tables.FW_NODE
                                        .ID
                                        .eq(nodeId)
                                        .and(
                                                Tables.FW_NODE.TYPE_ID.eq(
                                                        PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                                        .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code())))))
            throw new IllegalArgumentException("Active authorization role is required: " + nodeId);
    }

    private void validateExpiry(OffsetDateTime validUntil) {
        if (validUntil != null && !validUntil.isAfter(OffsetDateTime.now(clock)))
            throw new IllegalArgumentException("validUntil must be in the future");
    }

    /**
     * Framework admin Gate targets whose actions may only be granted to Platform Administrator
     * (PLATFORM / AUTH / PLUGIN / SECRET), independent of action-name prefix.
     */
    static boolean isPlatformOwnedAdminTarget(UUID targetNodeId) {
        return PlatformBootstrap.PLATFORM_NODE_ID.equals(targetNodeId)
                || PlatformBootstrap.AUTH_NODE_ID.equals(targetNodeId)
                || PlatformBootstrap.PLUGIN_NODE_ID.equals(targetNodeId)
                || PlatformBootstrap.SECRET_NODE_ID.equals(targetNodeId);
    }

    public record Membership(
            UUID id,
            UUID humanNodeId,
            UUID roleNodeId,
            String status,
            long revision,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            UUID grantedByHumanNodeId,
            OffsetDateTime revokedAt) {}

    public record Permission(
            UUID id,
            UUID roleNodeId,
            String action,
            String status,
            long revision,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            UUID grantedByHumanNodeId,
            OffsetDateTime revokedAt) {}

    public static class AuthRoleConflictException extends RuntimeException {
        public AuthRoleConflictException(String message) {
            super(message);
        }
    }
}
