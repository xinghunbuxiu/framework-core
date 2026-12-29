package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import io.framework.api.node.NodeManifest;
import io.framework.api.node.NodeHandler;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.auth.authorization.AppAuthorizationService;
import io.framework.core.auth.role.AuthRoleService;
import io.framework.core.auth.audit.AuthorizationDecisionAuditService;
import io.framework.core.auth.authorization.PlatformAdministratorGuard;
import io.framework.core.auth.service.ServiceCredentialService;
import io.framework.core.auth.oauth.OAuthClientService;
import io.framework.core.auth.human.HumanIdentityService;
import io.framework.core.gate.GateRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthNodeRegistrarTest {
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
        AuthNodeRegistrar registrar = new AuthNodeRegistrar(gate, availability, relations,
            authorization, appLifecycle, roles, audit, serviceCredentials, oauthClients, administrators, humanIdentities, new ObjectMapper());

        registrar.register();

        ArgumentCaptor<NodeManifest> manifest = ArgumentCaptor.forClass(NodeManifest.class);
        verify(gate).register(manifest.capture(), anyMap());
        assertThat(manifest.getValue().nodeId()).isEqualTo(PlatformBootstrap.AUTH_NODE_ID);
        assertThat(manifest.getValue().nodeType()).isEqualTo("SYS/AUTH");
        assertThat(manifest.getValue().entries()).hasSize(29);
        assertThat(entry(manifest.getValue(), "auth.app-action-request.submit-pack")).isNotNull();
        assertThat(entry(manifest.getValue(), "auth.app-action-request.list-pending")).isNotNull();
        assertThat(entry(manifest.getValue(), "auth.app-action-request.review-batch")).isNotNull();

        NodeManifest.Entry submit = entry(manifest.getValue(), "auth.app-action-request.submit");
        assertThat(submit.clientAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(submit.humanAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(submit.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);

        for (String action : AuthNodeRegistrar.administrativeActionIds()) {
            NodeManifest.Entry admin = entry(manifest.getValue(), action);
            assertThat(admin.clientAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
            assertThat(admin.humanAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
            assertThat(admin.authorization()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        }
        NodeManifest.Entry passwordChange = entry(manifest.getValue(), "auth.human.password.change");
        assertThat(passwordChange.clientAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(passwordChange.humanAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(passwordChange.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(AuthNodeRegistrar.administrativeActionIds())
            .doesNotContain("auth.human.password.change");

        NodeManifest.Entry humanAudit = entry(manifest.getValue(), "auth.audit.read-human");
        assertThat(humanAudit.clientAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(humanAudit.humanAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(humanAudit.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);

        NodeManifest.Entry appAudit = entry(manifest.getValue(), "auth.audit.read-app");
        assertThat(appAudit.clientAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(appAudit.humanAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(appAudit.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        AuthNodeRegistrar.administrativeActionIds().forEach(action ->
            verify(relations).ensurePlatformAdministratorActionGrant(action));
    }

    @Test
    void roleHandlersDelegateUsingTheAuthenticatedHumanContext() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AuthNodeRegistrar registrar = new AuthNodeRegistrar(gate, availability, relations,
            authorization, appLifecycle, roles, audit, serviceCredentials, oauthClients, administrators, humanIdentities, mapper);
        registrar.register();

        ArgumentCaptor<Map> handlersCaptor = ArgumentCaptor.forClass(Map.class);
        verify(gate).register(any(NodeManifest.class), handlersCaptor.capture());
        @SuppressWarnings("unchecked")
        Map<String, NodeHandler> handlers = (Map<String, NodeHandler>) handlersCaptor.getValue();

        UUID humanId = UUID.randomUUID();
        UUID roleId = UUID.randomUUID();
        AuthenticatedContext context = new AuthenticatedContext(null, null, humanId, Map.of());
        when(roles.createRole("Support", "Support operators", context)).thenReturn(roleId);
        JsonNode created = handlers.get("auth.role.create").handle(
            mapper.createObjectNode().put("name", "Support").put("description", "Support operators"), context);
        assertThat(created.asText()).isEqualTo(roleId.toString());
        verify(roles).createRole("Support", "Support operators", context);

        UUID membershipId = UUID.randomUUID();
        when(roles.getMembership(membershipId, context)).thenReturn(new AuthRoleService.Membership(
            membershipId, humanId, roleId, "ACTIVE", 1,
            OffsetDateTime.parse("2026-01-01T00:00:00Z"), null, humanId, null));
        JsonNode membership = handlers.get("auth.role.membership.get").handle(
            mapper.createObjectNode().put("membershipId", membershipId.toString()), context);
        assertThat(membership.path("id").asText()).isEqualTo(membershipId.toString());
        verify(roles).getMembership(membershipId, context);
    }

    @Test
    void passwordChangeHandlerUsesTheAuthenticatedHumanContext() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AuthNodeRegistrar registrar = new AuthNodeRegistrar(gate, availability, relations,
            authorization, appLifecycle, roles, audit, serviceCredentials, oauthClients,
            administrators, humanIdentities, mapper);
        registrar.register();

        ArgumentCaptor<Map> handlersCaptor = ArgumentCaptor.forClass(Map.class);
        verify(gate).register(any(NodeManifest.class), handlersCaptor.capture());
        @SuppressWarnings("unchecked")
        Map<String, NodeHandler> handlers = (Map<String, NodeHandler>) handlersCaptor.getValue();

        UUID humanId = UUID.randomUUID();
        AuthenticatedContext context = new AuthenticatedContext(null, null, humanId, Map.of());
        JsonNode result = handlers.get("auth.human.password.change").handle(
            mapper.createObjectNode().put("currentPassword", "old-password")
                .put("newPassword", "new-password-123"), context);

        assertThat(result.path("status").asText()).isEqualTo("PASSWORD_CHANGED");
        verify(humanIdentities).changePassword(context, "old-password", "new-password-123");
    }

    @Test
    void oauthClientListOutputMatchesItsDeclaredGateSchema() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AuthNodeRegistrar registrar = new AuthNodeRegistrar(gate, availability, relations,
            authorization, appLifecycle, roles, audit, serviceCredentials, oauthClients,
            administrators, humanIdentities, mapper);
        registrar.register();
        ArgumentCaptor<NodeManifest> manifest = ArgumentCaptor.forClass(NodeManifest.class);
        ArgumentCaptor<Map> handlersCaptor = ArgumentCaptor.forClass(Map.class);
        verify(gate).register(manifest.capture(), handlersCaptor.capture());
        AuthenticatedContext human = new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of());
        when(oauthClients.list(human)).thenReturn(java.util.List.of());
        @SuppressWarnings("unchecked")
        Map<String, NodeHandler> handlers = (Map<String, NodeHandler>) handlersCaptor.getValue();
        JsonNode output = handlers.get("auth.oauth-client.list").handle(mapper.createObjectNode(), human);
        var factory = com.networknt.schema.JsonSchemaFactory.getInstance(
            com.networknt.schema.SpecVersion.VersionFlag.V202012);
        assertThat(output.isArray()).isTrue();
        assertThat(factory.getSchema(entry(manifest.getValue(), "auth.oauth-client.list").outputSchema())
            .validate(output)).isEmpty();
    }

    @Test
    void refusesToRegisterWhenReservedAuthNodeIsNotActive() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(false);
        AuthNodeRegistrar registrar = new AuthNodeRegistrar(gate, availability, relations,
            authorization, appLifecycle, roles, audit, serviceCredentials, oauthClients, administrators, humanIdentities, new ObjectMapper());

        assertThatThrownBy(registrar::register)
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("must be active");
        verifyNoInteractions(gate, relations);
    }

    private NodeManifest.Entry entry(NodeManifest manifest, String action) {
        return manifest.entries().stream().filter(value -> value.action().equals(action))
            .findFirst().orElseThrow();
    }
}
