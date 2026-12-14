package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.auth.human.HumanCredentialDtos;
import io.framework.core.auth.human.HumanIdentityService;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * One-shot operator provisioning. Remove the secret-bearing environment
 * variables and disable the switch immediately after the first successful start.
 */
@Component
@ConditionalOnProperty(prefix = "framework.auth.initial-administrator",
    name = "enabled", havingValue = "true")
public class InitialPlatformAdministratorProvisioner {
    private final HumanIdentityService identities;
    private final NodeRelationService relations;
    private final ObjectMapper objectMapper;
    private final String displayName;
    private final String identifier;
    private final String password;

    public InitialPlatformAdministratorProvisioner(
        HumanIdentityService identities,
        NodeRelationService relations,
        ObjectMapper objectMapper,
        @org.springframework.beans.factory.annotation.Value(
            "${framework.auth.initial-administrator.display-name}") String displayName,
        @org.springframework.beans.factory.annotation.Value(
            "${framework.auth.initial-administrator.identifier}") String identifier,
        @org.springframework.beans.factory.annotation.Value(
            "${framework.auth.initial-administrator.password}") String password
    ) {
        this.identities = identities;
        this.relations = relations;
        this.objectMapper = objectMapper;
        this.displayName = displayName;
        this.identifier = identifier;
        this.password = password;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void provisionAfterPlatformBootstrap() {
        HumanCredentialDtos.CreatedIdentity created =
            identities.create(displayName, identifier, password);
        relations.createHumanRoleMembership(new NodeRelationDtos.CreateRequest(
            created.humanIdentityNodeId(), "AUTH.MEMBER_OF",
            PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, null, null,
            objectMapper.createObjectNode()), created.humanIdentityNodeId());
    }
}
