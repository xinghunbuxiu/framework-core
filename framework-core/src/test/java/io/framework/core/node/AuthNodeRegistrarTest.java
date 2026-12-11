package io.framework.core.node;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeManifest;
import io.framework.core.auth.AppAuthorizationService;
import io.framework.core.gate.GateRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthNodeRegistrarTest {
    @Mock GateRegistry gate;
    @Mock NodeAvailability availability;
    @Mock NodeRelationService relations;
    @Mock AppAuthorizationService authorization;

    @Test
    void registersAuthActionsWithSeparateServiceAndHumanSecurityRequirements() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(true);
        AuthNodeRegistrar registrar = new AuthNodeRegistrar(gate, availability, relations,
            authorization, new ObjectMapper());

        registrar.register();

        ArgumentCaptor<NodeManifest> manifest = ArgumentCaptor.forClass(NodeManifest.class);
        verify(gate).register(manifest.capture(), anyMap());
        assertThat(manifest.getValue().nodeId()).isEqualTo(PlatformBootstrap.AUTH_NODE_ID);
        assertThat(manifest.getValue().nodeType()).isEqualTo("SYS/AUTH");
        assertThat(manifest.getValue().entries()).hasSize(4);

        NodeManifest.Entry submit = entry(manifest.getValue(), "auth.app-action-request.submit");
        assertThat(submit.clientAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(submit.humanAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
        assertThat(submit.authorization()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);

        for (String action : new String[] {
            "auth.app-action-request.review",
            "auth.app-action-grant.revoke",
            "auth.app-action-request.get-review"
        }) {
            NodeManifest.Entry admin = entry(manifest.getValue(), action);
            assertThat(admin.clientAuthentication()).isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
            assertThat(admin.humanAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
            assertThat(admin.authorization()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        }
        verify(relations).ensurePlatformAdministratorActionGrant("auth.app-action-request.review");
        verify(relations).ensurePlatformAdministratorActionGrant("auth.app-action-grant.revoke");
        verify(relations).ensurePlatformAdministratorActionGrant("auth.app-action-request.get-review");
    }

    @Test
    void refusesToRegisterWhenReservedAuthNodeIsNotActive() {
        when(availability.isActive(PlatformBootstrap.AUTH_NODE_ID)).thenReturn(false);
        AuthNodeRegistrar registrar = new AuthNodeRegistrar(gate, availability, relations,
            authorization, new ObjectMapper());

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
