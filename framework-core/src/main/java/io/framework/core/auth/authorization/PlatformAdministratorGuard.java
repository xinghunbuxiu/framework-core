package io.framework.core.auth.authorization;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import static io.framework.core.auth.authorization.AuthorizationAuthTables.NODE;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.RELATION;
import static io.framework.core.auth.authorization.AuthorizationCodes.AUTH_MEMBER_OF;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;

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

        Table<?> human = NODE.as("human");
        Table<?> membership = RELATION.as("membership");
        Table<?> role = NODE.as("role");

        Field<UUID> humanId = field(name("human", "id"), UUID.class);
        Field<UUID> humanTypeId = field(name("human", "type_id"), UUID.class);
        Field<String> humanStatus = field(name("human", "status"), String.class);

        Field<UUID> membershipSourceNodeId = field(name("membership", "source_node_id"), UUID.class);
        Field<UUID> membershipSourceNodeTypeId =
            field(name("membership", "source_node_type_id"), UUID.class);
        Field<UUID> membershipTargetNodeId = field(name("membership", "target_node_id"), UUID.class);
        Field<UUID> membershipDeclaredByNodeId =
            field(name("membership", "declared_by_node_id"), UUID.class);
        Field<String> membershipRelationType = field(name("membership", "relation_type"), String.class);
        Field<String> membershipStatus = field(name("membership", "status"), String.class);
        Field<OffsetDateTime> membershipValidFrom =
            field(name("membership", "valid_from"), OffsetDateTime.class);
        Field<OffsetDateTime> membershipValidUntil =
            field(name("membership", "valid_until"), OffsetDateTime.class);

        Field<UUID> roleId = field(name("role", "id"), UUID.class);
        Field<UUID> roleTypeId = field(name("role", "type_id"), UUID.class);
        Field<String> roleStatus = field(name("role", "status"), String.class);

        Integer allowed = dsl.selectCount()
            .from(human)
            .join(membership).on(membershipSourceNodeId.eq(humanId)
                .and(membershipSourceNodeTypeId.eq(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                .and(membershipTargetNodeId.eq(PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                .and(membershipDeclaredByNodeId.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                .and(membershipRelationType.eq(AUTH_MEMBER_OF))
                .and(membershipStatus.eq(AuthorizationRelationStatus.ACTIVE.code()))
                .and(membershipValidFrom.le(now))
                .and(membershipValidUntil.isNull().or(membershipValidUntil.gt(now))))
            .join(role).on(roleId.eq(membershipTargetNodeId)
                .and(roleTypeId.eq(PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                .and(roleStatus.eq(AuthorizationNodeStatus.ACTIVE.code())))
            .where(humanId.eq(humanNodeId)
                .and(humanTypeId.eq(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                .and(humanStatus.eq(AuthorizationNodeStatus.ACTIVE.code())))
            .fetchOne(0, Integer.class);
        return allowed != null && allowed == 1;
    }

    private boolean isSingleHumanContext(AuthenticatedContext context) {
        return context != null && context.humanNodeId() != null
            && context.serviceNodeId() == null && context.clientId() == null;
    }
}
