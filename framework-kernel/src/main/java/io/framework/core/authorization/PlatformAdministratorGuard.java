package io.framework.core.authorization;

import static io.framework.core.authorization.AuthorizationCodes.AUTH_MEMBER_OF;
import static io.framework.core.jooq.Tables.FW_NODE;
import static io.framework.core.jooq.Tables.FW_NODE_RELATION;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.PlatformBootstrap;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Enforces the human platform-administrator boundary for privileged Auth operations. */
@Component
public class PlatformAdministratorGuard
        implements io.framework.api.security.PlatformAdministration {
    private final DSLContext dsl;
    private final Clock clock;

    public PlatformAdministratorGuard(DSLContext dsl, Clock clock) {
        this.dsl = dsl;
        this.clock = clock;
    }

    public UUID requireHumanAdministrator(AuthenticatedContext context) {
        if (!isSingleHumanContext(context))
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A single HUMAN-authenticated Framework context is required for platform administration");
        if (!isHumanAdministrator(context))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Platform Administrator membership is required");
        return context.humanNodeId();
    }

    public boolean isHumanAdministrator(AuthenticatedContext context) {
        if (!isSingleHumanContext(context)) return false;
        UUID humanNodeId = context.humanNodeId();
        OffsetDateTime now = OffsetDateTime.now(clock);

        var human = FW_NODE.as("human");
        var membership = FW_NODE_RELATION.as("membership");
        var role = FW_NODE.as("role");

        Integer allowed =
                dsl.selectCount()
                        .from(human)
                        .join(membership)
                        .on(
                                membership
                                        .SOURCE_NODE_ID
                                        .eq(human.ID)
                                        .and(
                                                membership.SOURCE_NODE_TYPE_ID.eq(
                                                        PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                                        .and(
                                                membership.TARGET_NODE_ID.eq(
                                                        PlatformBootstrap
                                                                .PLATFORM_ADMINISTRATOR_ROLE_ID))
                                        .and(
                                                membership.DECLARED_BY_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID))
                                        .and(membership.RELATION_TYPE.eq(AUTH_MEMBER_OF))
                                        .and(
                                                membership.STATUS.eq(
                                                        AuthorizationRelationStatus.ACTIVE.code()))
                                        .and(membership.VALID_FROM.le(now))
                                        .and(
                                                membership
                                                        .VALID_UNTIL
                                                        .isNull()
                                                        .or(membership.VALID_UNTIL.gt(now))))
                        .join(role)
                        .on(
                                role.ID
                                        .eq(membership.TARGET_NODE_ID)
                                        .and(role.TYPE_ID.eq(PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                                        .and(role.STATUS.eq(AuthorizationNodeStatus.ACTIVE.code())))
                        .where(
                                human.ID
                                        .eq(humanNodeId)
                                        .and(
                                                human.TYPE_ID.eq(
                                                        PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                                        .and(
                                                human.STATUS.eq(
                                                        AuthorizationNodeStatus.ACTIVE.code())))
                        .fetchOne(0, Integer.class);
        return allowed != null && allowed == 1;
    }

    /**
     * Serializes all mutations that can affect the reserved administrator membership set. Call
     * before locking a membership relation or HUMAN Node.
     */
    public void lockPlatformAdministratorRole() {
        var role = FW_NODE.as("platform_admin_role_lock");
        var row =
                dsl.select(role.ID, role.TYPE_ID, role.STATUS)
                        .from(role)
                        .where(role.ID.eq(PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                        .forUpdate()
                        .fetchOne();
        if (row == null
                || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(row.get(role.TYPE_ID))
                || !AuthorizationNodeStatus.ACTIVE.code().equals(row.get(role.STATUS))) {
            throw new IllegalStateException(
                    "Reserved Platform Administrator role is missing or inactive");
        }
    }

    public boolean hasPermanentAdministratorMembershipExcluding(UUID membershipId) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        var human = FW_NODE.as("permanent_admin_human");
        var membership = FW_NODE_RELATION.as("permanent_admin_membership");
        var role = FW_NODE.as("permanent_admin_role");
        var condition =
                membership
                        .TARGET_NODE_ID
                        .eq(PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID)
                        .and(membership.DECLARED_BY_NODE_ID.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                        .and(membership.RELATION_TYPE.eq(AUTH_MEMBER_OF))
                        .and(membership.STATUS.eq(AuthorizationRelationStatus.ACTIVE.code()))
                        .and(membership.VALID_FROM.le(now))
                        .and(membership.VALID_UNTIL.isNull())
                        .and(human.TYPE_ID.eq(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                        .and(human.STATUS.eq(AuthorizationNodeStatus.ACTIVE.code()))
                        .and(role.TYPE_ID.eq(PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                        .and(role.STATUS.eq(AuthorizationNodeStatus.ACTIVE.code()));
        if (membershipId != null) condition = condition.and(membership.ID.ne(membershipId));
        Integer count =
                dsl.selectCount()
                        .from(human)
                        .join(membership)
                        .on(
                                membership
                                        .SOURCE_NODE_ID
                                        .eq(human.ID)
                                        .and(
                                                membership.SOURCE_NODE_TYPE_ID.eq(
                                                        PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID)))
                        .join(role)
                        .on(role.ID.eq(membership.TARGET_NODE_ID))
                        .where(condition)
                        .fetchOne(0, Integer.class);
        return count != null && count > 0;
    }

    /**
     * Historical administrator identities are retained permanently, including after demotion. This
     * is intentionally stronger than the active-membership continuity check.
     */
    public boolean hasAdministratorMembershipHistory(UUID humanNodeId) {
        return dsl.fetchExists(
                dsl.selectOne()
                        .from(FW_NODE_RELATION)
                        .where(
                                FW_NODE_RELATION
                                        .SOURCE_NODE_ID
                                        .eq(humanNodeId)
                                        .and(
                                                FW_NODE_RELATION.SOURCE_NODE_TYPE_ID.eq(
                                                        PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                                        .and(
                                                FW_NODE_RELATION.TARGET_NODE_ID.eq(
                                                        PlatformBootstrap
                                                                .PLATFORM_ADMINISTRATOR_ROLE_ID))
                                        .and(
                                                FW_NODE_RELATION.DECLARED_BY_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID))
                                        .and(FW_NODE_RELATION.RELATION_TYPE.eq(AUTH_MEMBER_OF))));
    }

    private boolean isSingleHumanContext(AuthenticatedContext context) {
        return context != null
                && context.humanNodeId() != null
                && context.serviceNodeId() == null
                && context.clientId() == null;
    }
}
