package io.framework.core.authorization.role;

import static io.framework.core.authorization.AuthorizationCodes.AUTH_MEMBER_OF;
import static io.framework.core.jooq.Tables.FW_NODE;
import static io.framework.core.jooq.Tables.FW_NODE_RELATION;

import io.framework.api.node.NodeStatus;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.AuthorizationRelationStatus;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.node.PlatformBootstrap;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Reads only the verified caller's active role facts from existing platform relations.
 * Authentication remains with Gate; this result never grants a Framework action or an App resource.
 * A consistent read snapshot keeps the role list and administrator fact in the same decision view.
 */
@Service
public class HumanAuthorizationFactsReader {
    private static final int MAX_ROLES = 1000;
    private final DSLContext dsl;
    private final Clock clock;
    private final PlatformAdministratorGuard administrators;

    public HumanAuthorizationFactsReader(
            DSLContext dsl, Clock clock, PlatformAdministratorGuard administrators) {
        this.dsl = dsl;
        this.clock = clock;
        this.administrators = administrators;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Facts readCurrent(AuthenticatedContext context) {
        if (context == null
                || context.humanNodeId() == null
                || context.serviceNodeId() != null
                || context.clientId() != null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "HUMAN-only context required");
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        var human = FW_NODE.as("facts_human");
        var membership = FW_NODE_RELATION.as("facts_membership");
        var role = FW_NODE.as("facts_role");
        List<UUID> roleIds =
                dsl.selectDistinct(role.ID)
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
                                        .and(role.STATUS.eq(NodeStatus.ACTIVE.code())))
                        .where(
                                human.ID
                                        .eq(context.humanNodeId())
                                        .and(
                                                human.TYPE_ID.eq(
                                                        PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                                        .and(human.STATUS.eq(NodeStatus.ACTIVE.code())))
                        .orderBy(role.ID)
                        .limit(MAX_ROLES + 1)
                        .fetch(role.ID);
        // Never return a partial membership list that could produce a misleading policy result.
        if (roleIds.size() > MAX_ROLES) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Role facts exceed bounded response size");
        }
        return new Facts(
                context.humanNodeId(), administrators.isHumanAdministrator(context), roleIds);
    }

    /**
     * Caller facts only; immutable identities, no session credentials or inferred action grants.
     */
    public record Facts(UUID humanNodeId, boolean platformAdministrator, List<UUID> roleIds) {
        public Facts {
            roleIds = List.copyOf(roleIds);
        }
    }
}
