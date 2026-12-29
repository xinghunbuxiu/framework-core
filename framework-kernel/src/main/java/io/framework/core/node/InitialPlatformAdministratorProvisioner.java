package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.api.security.AuthenticationProvisioning;
import io.framework.core.jooq.Tables;
import java.time.Clock;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * One-shot operator provisioning. Remove the secret-bearing environment variables and disable the
 * switch immediately after the first successful start.
 */
@Component
@Order(100)
@ConditionalOnProperty(
        prefix = "framework.auth.initial-administrator",
        name = "enabled",
        havingValue = "true")
public class InitialPlatformAdministratorProvisioner implements ApplicationRunner {
    private final DSLContext dsl;
    private final Clock clock;
    private final AuthenticationProvisioning identities;
    private final NodeRelationService relations;
    private final ObjectMapper objectMapper;
    private final String displayName;
    private final String identifier;
    private final String password;

    public InitialPlatformAdministratorProvisioner(
            DSLContext dsl,
            Clock clock,
            AuthenticationProvisioning identities,
            NodeRelationService relations,
            ObjectMapper objectMapper,
            @org.springframework.beans.factory.annotation.Value(
                            "${framework.auth.initial-administrator.display-name}")
                    String displayName,
            @org.springframework.beans.factory.annotation.Value(
                            "${framework.auth.initial-administrator.identifier}")
                    String identifier,
            @org.springframework.beans.factory.annotation.Value(
                            "${framework.auth.initial-administrator.password}")
                    String password) {
        this.dsl = dsl;
        this.clock = clock;
        this.identities = identities;
        this.relations = relations;
        this.objectMapper = objectMapper;
        this.displayName = displayName;
        this.identifier = identifier;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // ApplicationRunner is invoked through Spring's proxy; an internal call alone cannot start
        // a transaction.
        provisionAfterPlatformBootstrap();
    }

    @Transactional
    public void provisionAfterPlatformBootstrap() {
        String state =
                dsl.select(Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS)
                        .from(Tables.FW_PLATFORM_BOOTSTRAP_STATE)
                        .where(
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATE_KEY.eq(
                                        PlatformBootstrapState.INITIAL_ADMINISTRATOR))
                        .forUpdate()
                        .fetchOne(Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS);
        if (state == null)
            throw new IllegalStateException("Initial administrator bootstrap-state row is missing");
        if (!PlatformBootstrapState.PENDING.equals(state))
            throw new IllegalStateException(
                    "Initial administrator provisioning has already completed; use the secured credential lifecycle");

        lockPlatformAdministratorRole();
        java.util.UUID created = identities.createInitialHuman(displayName, identifier, password);
        relations.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        created,
                        NodeCodes.AUTH_MEMBER_OF,
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        objectMapper.createObjectNode()));

        int completed =
                dsl.update(Tables.FW_PLATFORM_BOOTSTRAP_STATE)
                        .set(
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS,
                                PlatformBootstrapState.COMPLETED)
                        .set(Tables.FW_PLATFORM_BOOTSTRAP_STATE.HUMAN_NODE_ID, created)
                        .set(
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.COMPLETED_AT,
                                OffsetDateTime.now(clock))
                        .where(
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE
                                        .STATE_KEY
                                        .eq(PlatformBootstrapState.INITIAL_ADMINISTRATOR)
                                        .and(
                                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS.eq(
                                                        PlatformBootstrapState.PENDING)))
                        .execute();
        if (completed != 1)
            throw new IllegalStateException(
                    "Initial administrator bootstrap-state transition failed");
    }

    private void lockPlatformAdministratorRole() {
        var role =
                dsl.select(Tables.FW_NODE.ID, Tables.FW_NODE.TYPE_ID, Tables.FW_NODE.STATUS)
                        .from(Tables.FW_NODE)
                        .where(
                                Tables.FW_NODE.ID.eq(
                                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                        .forUpdate()
                        .fetchOne();
        if (role == null
                || !PlatformBootstrap.AUTH_ROLE_TYPE_ID.equals(role.get(Tables.FW_NODE.TYPE_ID))
                || !NodeStatus.ACTIVE.code().equals(role.get(Tables.FW_NODE.STATUS)))
            throw new IllegalStateException(
                    "Reserved Platform Administrator role is missing or inactive");
    }
}
