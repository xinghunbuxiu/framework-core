package io.framework.core.authorization.role;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.jooq.DSLContext;
import org.jooq.Select;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class AuthRoleServiceTest {

    static Stream<Arguments> platformOwnedAdminTargets() {
        return Stream.of(
                Arguments.of(
                        PlatformBootstrap.PLATFORM_NODE_ID, "SYS/PLATFORM", "platform.maintenance"),
                Arguments.of(PlatformBootstrap.AUTH_NODE_ID, "SYS/AUTH", "auth.role.create"),
                Arguments.of(
                        PlatformBootstrap.PLUGIN_NODE_ID, "SYS/PLUGIN", "plugin.service.grant"),
                Arguments.of(PlatformBootstrap.SECRET_NODE_ID, "SYS/SECRET", "secret.center.read"));
    }

    @ParameterizedTest
    @MethodSource("platformOwnedAdminTargets")
    void platformOwnedAdminActionsAreReservedForPlatformAdministrator(
            UUID targetNodeId, String nodeCode, String actionId) {
        DSLContext dsl = mock(DSLContext.class);
        NodeService nodes = mock(NodeService.class);
        GateRegistry gate = mock(GateRegistry.class);
        AuthRoleRelationStore relations = mock(AuthRoleRelationStore.class);
        PlatformAdministratorGuard administrator = mock(PlatformAdministratorGuard.class);
        UUID actorId = UUID.randomUUID();
        UUID nonAdministratorRoleId = UUID.randomUUID();
        AuthenticatedContext actor = new AuthenticatedContext(null, null, actorId, Map.of());
        when(administrator.requireHumanAdministrator(actor)).thenReturn(actorId);
        doReturn(true).when(dsl).fetchExists(any(Select.class));

        var schema =
                new com.fasterxml.jackson.databind.ObjectMapper()
                        .createObjectNode()
                        .put("type", "object");
        var declaration =
                new NodeManifest.Entry(
                        actionId,
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema,
                        schema);
        when(gate.find(actionId))
                .thenReturn(
                        new GateRegistry.RegisteredEntry(
                                targetNodeId,
                                nodeCode,
                                declaration,
                                (NodeHandler) (input, context) -> schema));
        var service =
                new AuthRoleService(dsl, nodes, gate, relations, Clock.systemUTC(), administrator);

        assertThatThrownBy(
                        () ->
                                service.grantAction(
                                        nonAdministratorRoleId,
                                        actionId,
                                        actor,
                                        OffsetDateTime.now().plusMinutes(5)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));

        verifyNoInteractions(relations);
    }

    @Test
    void isPlatformOwnedAdminTargetCoversBootstrapAdminNodesOnly() {
        assertThat(AuthRoleService.isPlatformOwnedAdminTarget(PlatformBootstrap.PLATFORM_NODE_ID))
                .isTrue();
        assertThat(AuthRoleService.isPlatformOwnedAdminTarget(PlatformBootstrap.AUTH_NODE_ID))
                .isTrue();
        assertThat(AuthRoleService.isPlatformOwnedAdminTarget(PlatformBootstrap.PLUGIN_NODE_ID))
                .isTrue();
        assertThat(AuthRoleService.isPlatformOwnedAdminTarget(PlatformBootstrap.SECRET_NODE_ID))
                .isTrue();
        assertThat(AuthRoleService.isPlatformOwnedAdminTarget(UUID.randomUUID())).isFalse();
    }
}
