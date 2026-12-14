package io.framework.core.auth.authorization;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.PlatformBootstrap;
import org.springframework.http.HttpStatus;
import org.jooq.DSLContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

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
        org.jooq.Record row = dsl.fetchOne("""
            SELECT count(*)
            FROM fw_node human
            JOIN fw_node_relation membership
              ON membership.source_node_id=human.id
             AND membership.source_node_type_id=?
             AND membership.target_node_id=?
             AND membership.declared_by_node_id=?
             AND membership.relation_type='AUTH.MEMBER_OF'
             AND membership.status='ACTIVE'
             AND membership.valid_from<=?::timestamptz
             AND (membership.valid_until IS NULL OR membership.valid_until>?::timestamptz)
            JOIN fw_node role
              ON role.id=membership.target_node_id
             AND role.type_id=? AND role.status='ACTIVE'
            WHERE human.id=? AND human.type_id=? AND human.status='ACTIVE'
            """, PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
            PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, now, now,
            PlatformBootstrap.AUTH_ROLE_TYPE_ID, humanNodeId, PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        Integer allowed = row.get(0, Integer.class);
        return allowed != null && allowed == 1;
    }

    private boolean isSingleHumanContext(AuthenticatedContext context) {
        return context != null && context.humanNodeId() != null
            && context.serviceNodeId() == null && context.clientId() == null;
    }
}
