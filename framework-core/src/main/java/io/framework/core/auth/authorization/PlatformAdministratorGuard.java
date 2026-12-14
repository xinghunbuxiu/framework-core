package io.framework.core.auth.authorization;

import static io.framework.core.jooq.Tables.FW_NODE;
import static io.framework.core.jooq.Tables.FW_NODE_RELATION;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import static io.framework.core.auth.authorization.AuthorizationCodes.AUTH_MEMBER_OF;

/** Enforces the human platform-administrator boundary for privileged Auth operations. */
@Component
public class PlatformAdministratorGuard {
    private final DSLContext dsl;
    private final Clock clock;

    public PlatformAdministratorGuard(DSLContext dsl, Clock clock) {
        this.dsl = dsl;
        this.clock = clock;
    }

    public UUID requireHumanAdministrator(AuthenticatedContext context) {
        if (!isSingleHumanContext(context))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "A single HUMAN-authenticated Framework context is required for platform administration");
        if (!isHumanAdministrator(context))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Platform Administrator membership is required");
        return context.humanNodeId();
    }

    public boolean isHumanAdministrator(AuthenticatedContext context) {
        if (!isSingleHumanContext(context)) return false;
        UUID humanNodeId = context.humanNodeId();
        OffsetDateTime now = OffsetDateTime.now(clock);

        var human = FW_NODE.as("human");
        var membership = FW_NODE_RELATION.as("membership");
        var role = FW_NODE.as("role");

        Integer allowed = dsl.selectCount()
            .from(human)
            .join(membership).on(membership.SOURCE_NODE_ID.eq(human.ID)
                .and(membership.SOURCE_NODE_TYPE_ID.eq(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                .and(membership.TARGET_NODE_ID.eq(PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                .and(membership.DECLARED_BY_NODE_ID.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                .and(membership.RELATION_TYPE.eq(AUTH_MEMBER_OF))
                .and(membership.STATUS.eq(AuthorizationRelationStatus.ACTIVE.code()))
                .and(membership.VALID_FROM.le(now))
                .and(membership.VALID_UNTIL.isNull().or(membership.VALID_UNTIL.gt(now))))
            .join(role).on(role.ID.eq(membership.TARGET_NODE_ID)
                .and(role.TYPE_ID.eq(PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                .and(role.STATUS.eq(AuthorizationNodeStatus.ACTIVE.code())))
            .where(human.ID.eq(humanNodeId)
                .and(human.TYPE_ID.eq(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                .and(human.STATUS.eq(AuthorizationNodeStatus.ACTIVE.code())))
            .fetchOne(0, Integer.class);
        return allowed != null && allowed == 1;
    }

    private boolean isSingleHumanContext(AuthenticatedContext context) {
        return context != null && context.humanNodeId() != null
            && context.serviceNodeId() == null && context.clientId() == null;
    }
}
