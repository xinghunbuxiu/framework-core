package io.framework.core.auth;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.PlatformBootstrap;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Enforces the human platform-administrator boundary for privileged Auth operations. */
@Component
public class PlatformAdministratorGuard {
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public PlatformAdministratorGuard(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public UUID requireHumanAdministrator(AuthenticatedContext context) {
        if (context == null || context.humanNodeId() == null
            || context.serviceNodeId() != null || context.clientId() != null)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,
                "A single HUMAN-authenticated Framework context is required for platform administration");
        UUID humanNodeId = context.humanNodeId();
        OffsetDateTime now = OffsetDateTime.now(clock);
        Integer allowed = jdbc.queryForObject("""
            SELECT count(*)
            FROM fw_node human
            JOIN fw_node_relation membership
              ON membership.source_node_id=human.id
             AND membership.source_node_type_id=?
             AND membership.target_node_id=?
             AND membership.declared_by_node_id=?
             AND membership.relation_type='AUTH.MEMBER_OF'
             AND membership.status='ACTIVE'
             AND membership.valid_from<=?
             AND (membership.valid_until IS NULL OR membership.valid_until>?)
            JOIN fw_node role
              ON role.id=membership.target_node_id
             AND role.type_id=? AND role.status='ACTIVE'
            WHERE human.id=? AND human.type_id=? AND human.status='ACTIVE'
            """, Integer.class, PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
            PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, now, now,
            PlatformBootstrap.AUTH_ROLE_TYPE_ID, humanNodeId, PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        if (allowed == null || allowed != 1)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Platform Administrator membership is required");
        return humanNodeId;
    }
}
