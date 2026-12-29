package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.gate.GateRegistry;
import io.framework.core.observability.DatabaseDiagnosticsService;
import io.framework.core.observability.RuntimeEventRepository;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CoreNodeRegistrarTest {
    @Mock GateRegistry gate;
    @Mock NodeAvailability availability;
    @Mock NodeService nodes;
    @Mock NodeTypeService nodeTypes;
    @Mock NodeAttrService attributes;
    @Mock AppRegistryService apps;
    @Mock RuntimeEventRepository runtimeEvents;
    @Mock DatabaseDiagnosticsService databaseDiagnostics;
    @Mock PlatformAdministratorGuard administrators;

    @Test
    void everyCoreManagementActionRequiresHumanAndFrameworkAuthorization() {
        when(availability.isActive(PlatformBootstrap.PLATFORM_NODE_ID)).thenReturn(true);
        CoreNodeRegistrar registrar =
                new CoreNodeRegistrar(
                        gate,
                        availability,
                        nodes,
                        nodeTypes,
                        attributes,
                        apps,
                        runtimeEvents,
                        databaseDiagnostics,
                        administrators,
                        new ObjectMapper());

        registrar.register();

        ArgumentCaptor<NodeManifest> manifest = ArgumentCaptor.forClass(NodeManifest.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, NodeHandler>> handlers = ArgumentCaptor.forClass(Map.class);
        verify(gate).register(manifest.capture(), handlers.capture());

        assertThat(manifest.getValue().nodeId()).isEqualTo(PlatformBootstrap.PLATFORM_NODE_ID);
        assertThat(manifest.getValue().nodeType()).isEqualTo("SYS/PLATFORM");
        assertThat(manifest.getValue().entries())
                .hasSize(CoreNodeRegistrar.administrativeActionIds().size());
        assertThat(handlers.getValue().keySet())
                .containsExactlyInAnyOrderElementsOf(CoreNodeRegistrar.administrativeActionIds());

        for (NodeManifest.Entry entry : manifest.getValue().entries()) {
            assertThat(entry.exposure()).isEqualTo(NodeManifest.Exposure.EXTERNAL);
            assertThat(entry.clientAuthentication())
                    .isEqualTo(NodeManifest.Requirement.NOT_REQUIRED);
            assertThat(entry.humanAuthentication()).isEqualTo(NodeManifest.Requirement.REQUIRED);
            assertThat(entry.authorization()).isEqualTo(NodeManifest.Requirement.REQUIRED);
        }
    }

    @Test
    void eachHandlerPerformsPlatformAdministratorCheckBeforeParsingOrExecutingInput() {
        when(availability.isActive(PlatformBootstrap.PLATFORM_NODE_ID)).thenReturn(true);
        CoreNodeRegistrar registrar =
                new CoreNodeRegistrar(
                        gate,
                        availability,
                        nodes,
                        nodeTypes,
                        attributes,
                        apps,
                        runtimeEvents,
                        databaseDiagnostics,
                        administrators,
                        new ObjectMapper());
        registrar.register();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, NodeHandler>> handlers = ArgumentCaptor.forClass(Map.class);
        verify(gate).register(any(NodeManifest.class), handlers.capture());

        AuthenticatedContext context =
                new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of());
        doThrow(new SecurityException("administrator check sentinel"))
                .when(administrators)
                .requireHumanAdministrator(context);
        for (NodeHandler handler : handlers.getValue().values()) {
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> handler.handle(new ObjectMapper().createObjectNode(), context))
                    .isInstanceOf(SecurityException.class)
                    .hasMessage("administrator check sentinel");
        }
        verify(administrators, times(CoreNodeRegistrar.administrativeActionIds().size()))
                .requireHumanAdministrator(context);
        verifyNoInteractions(
                nodes, nodeTypes, attributes, apps, runtimeEvents, databaseDiagnostics);
    }

    @Test
    void refusesRegistrationWhenPlatformRootIsNotActive() {
        when(availability.isActive(PlatformBootstrap.PLATFORM_NODE_ID)).thenReturn(false);
        CoreNodeRegistrar registrar =
                new CoreNodeRegistrar(
                        gate,
                        availability,
                        nodes,
                        nodeTypes,
                        attributes,
                        apps,
                        runtimeEvents,
                        databaseDiagnostics,
                        administrators,
                        new ObjectMapper());

        org.assertj.core.api.Assertions.assertThatThrownBy(registrar::register)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Platform root Node must be active");
        verifyNoInteractions(gate, administrators);
    }
}
