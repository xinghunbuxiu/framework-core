package io.framework.core.auth.role;

import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.auth.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.jooq.Select;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class AuthRoleServiceTest {
    @Test
    void everyPlatformOwnedActionIsReservedForPlatformAdministratorRegardlessOfActionPrefix() {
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

        var schema = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("type", "object");
        var declaration = new NodeManifest.Entry("platform.maintenance", NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.REQUIRED, schema, schema);
        when(gate.find("platform.maintenance")).thenReturn(new GateRegistry.RegisteredEntry(
            PlatformBootstrap.PLATFORM_NODE_ID, "SYS/PLATFORM", declaration,
            (NodeHandler) (input, context) -> schema));
        var service = new AuthRoleService(dsl, nodes, gate, relations, Clock.systemUTC(), administrator);

        assertThatThrownBy(() -> service.grantAction(nonAdministratorRoleId,
            "platform.maintenance", actor, OffsetDateTime.now().plusMinutes(5)))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> org.assertj.core.api.Assertions.assertThat(
                ((ResponseStatusException) exception).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        verifyNoInteractions(relations);
    }
}
