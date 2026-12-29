package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.oauth.OAuthClientService;
import io.framework.auth.internal.service.ServiceCredentialService;
import io.framework.core.authorization.AppAuthorizationService;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.authorization.audit.AuthorizationDecisionAuditService;
import io.framework.core.authorization.role.AuthRoleService;
import io.framework.core.gate.GateRegistry;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SystemNodeRegistrarTest {
    @Mock GateRegistry gate;
    @Mock NodeAvailability availability;
    @Mock NodeRelationService relations;
    @Mock AppAuthorizationService authorization;
    @Mock AppLifecycleService appLifecycle;
    @Mock AuthRoleService roles;
    @Mock AuthorizationDecisionAuditService audit;
    @Mock ServiceCredentialService serviceCredentials;
    @Mock OAuthClientService oauthClients;
    @Mock PlatformAdministratorGuard administrators;
    @Mock HumanIdentityService humanIdentities;

    @Test
    void registersAuthActionsWithSeparateServiceAndHumanSecurityRequirements() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(true);
        SystemNodeRegistrar registrar = registrar(new ObjectMapper());

        registrar.register();

        assertThat(registration().manifest().nodeId()).isEqualTo(PlatformBootstrap.AUTH_NODE_ID);
        assertThat(registration().manifest().nodeType()).isEqualTo("SYS/AUTH");
        assertThat(registration().manifest().entries()).hasSize(29);
        assertThat(entry(registration().manifest(), "auth.app-action-request.submit-pack"))
                .isNotNull();
        assertThat(entry(registration().manifest(), "auth.app-action-request.list-pending"))
                .isNotNull();
        assertThat(entry(registration().manifest(), "auth.app-action-request.review-batch"))
                .isNotNull();

        NodeManifest.Entry submit =
                entry(registration().manifest(), "auth.app-action-request.submit");
        assertThat(submit.clientAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(submit.humanAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(submit.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);

        for (String action : registrar.administrativeActionIds()) {
            NodeManifest.Entry admin = entry(registration().manifest(), action);
            assertThat(admin.clientAuthentication())
                    .isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
            assertThat(admin.humanAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
            assertThat(admin.authorization()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        }
        NodeManifest.Entry passwordChange =
                entry(registration().manifest(), "auth.human.password.change");
        assertThat(passwordChange.clientAuthentication())
                .isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(passwordChange.humanAuthentication())
                .isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(passwordChange.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(registrar.administrativeActionIds())
                .doesNotContain("auth.human.password.change");

        NodeManifest.Entry humanAudit = entry(registration().manifest(), "auth.audit.read-human");
        assertThat(humanAudit.clientAuthentication())
                .isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(humanAudit.humanAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(humanAudit.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);

        NodeManifest.Entry appAudit = entry(registration().manifest(), "auth.audit.read-app");
        assertThat(appAudit.clientAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(appAudit.humanAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(appAudit.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        registrar
                .administrativeActionIds()
                .forEach(
                        action -> verify(relations).ensurePlatformAdministratorActionGrant(action));
    }

    @Test
    void roleHandlersDelegateUsingTheAuthenticatedHumanContext() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        SystemNodeRegistrar registrar = registrar(mapper);
        registrar.register();

        @SuppressWarnings("unchecked")
        Map<String, NodeHandler> handlers = (Map<String, NodeHandler>) registration().handlers();

        UUID humanId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();
        AuthenticatedContext context = new AuthenticatedContext(null, null, humanId, Map.of());
        when(roles.createRole("Support", "Support operators", context)).thenReturn(roleId);
        JsonNode created =
                handlers.get("auth.role.create")
                        .handle(
                                mapper.createObjectNode()
                                        .put("name", "Support")
                                        .put("description", "Support operators"),
                                context);
        assertThat(created.asText()).isEqualTo(roleId.toString());
        verify(roles).createRole("Support", "Support operators", context);

        UUID membershipId = UUID.randomUUID();
        when(roles.getMembership(membershipId, context))
                .thenReturn(
                        new AuthRoleService.Membership(
                                membershipId,
                                humanId,
                                roleId,
                                "ACTIVE",
                                1,
                                OffsetDateTime.parse("2026-01-01T00:00:00Z"),
                                null,
                                humanId,
                                null));
        JsonNode membership =
                handlers.get("auth.role.membership.get")
                        .handle(
                                mapper.createObjectNode()
                                        .put("membershipId", membershipId.toString()),
                                context);
        assertThat(membership.path("id").asText()).isEqualTo(membershipId.toString());
        verify(roles).getMembership(membershipId, context);
    }

    @Test
    void passwordChangeHandlerUsesTheAuthenticatedHumanContext() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        SystemNodeRegistrar registrar = registrar(mapper);
        registrar.register();

        @SuppressWarnings("unchecked")
        Map<String, NodeHandler> handlers = (Map<String, NodeHandler>) registration().handlers();

        UUID humanId = UUID.randomUUID();
        AuthenticatedContext context = new AuthenticatedContext(null, null, humanId, Map.of());
        JsonNode result =
                handlers.get("auth.human.password.change")
                        .handle(
                                mapper.createObjectNode()
                                        .put("currentPassword", "old-password")
                                        .put("newPassword", "new-password-123"),
                                context);

        assertThat(result.path("status").asText()).isEqualTo("PASSWORD_CHANGED");
        verify(humanIdentities).changePassword(context, "old-password", "new-password-123");
    }

    @Test
    void oauthClientListOutputMatchesItsDeclaredGateSchema() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        SystemNodeRegistrar registrar = registrar(mapper);
        registrar.register();
        AuthenticatedContext human =
                new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of());
        when(oauthClients.list(human)).thenReturn(java.util.List.of());
        @SuppressWarnings("unchecked")
        Map<String, NodeHandler> handlers = (Map<String, NodeHandler>) registration().handlers();
        JsonNode output =
                handlers.get("auth.oauth-client.list").handle(mapper.createObjectNode(), human);
        var factory =
                com.networknt.schema.JsonSchemaFactory.getInstance(
                        com.networknt.schema.SpecVersion.VersionFlag.V202012);
        assertThat(output.isArray()).isTrue();
        assertThat(
                        factory.getSchema(
                                        entry(registration().manifest(), "auth.oauth-client.list")
                                                .outputSchema())
                                .validate(output))
                .isEmpty();
    }

    @Test
    void refusesToRegisterWhenReservedAuthNodeIsNotActive() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(false);
        SystemNodeRegistrar registrar = registrar(new ObjectMapper());

        assertThatThrownBy(registrar::register)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must be active");
        verifyNoInteractions(gate, relations);
    }

    private SystemNodeRegistrar registrar(ObjectMapper mapper) {
        var authorizationContribution =
                new io.framework.core.authorization.AuthorizationNodeActions(
                                authorization, appLifecycle, roles, audit, administrators, mapper)
                        .authorizationActions();
        var authenticationContribution =
                new io.framework.auth.internal.AuthenticationActions(
                                serviceCredentials,
                                oauthClients,
                                humanIdentities,
                                mapper,
                                administrators)
                        .authenticationGateContribution();
        return new SystemNodeRegistrar(
                gate,
                availability,
                relations,
                java.util.List.of(authorizationContribution, authenticationContribution));
    }

    private GateRegistry.NodeRegistration registration() {
        @SuppressWarnings({"unchecked", "rawtypes"})
        ArgumentCaptor<java.util.List<GateRegistry.NodeRegistration>> registrations =
                ArgumentCaptor.forClass((Class) java.util.List.class);
        verify(gate).registerBatch(registrations.capture());
        assertThat(registrations.getValue()).hasSize(1);
        return registrations.getValue().get(0);
    }

    private NodeManifest.Entry entry(NodeManifest manifest, String action) {
        return manifest.entries().stream()
                .filter(value -> value.action().equals(action))
                .findFirst()
                .orElseThrow();
    }
}
