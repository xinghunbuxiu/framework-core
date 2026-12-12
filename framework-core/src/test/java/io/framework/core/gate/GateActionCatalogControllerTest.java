package io.framework.core.gate;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.core.auth.ServiceTokenService;
import io.framework.core.node.NodeAvailability;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class GateActionCatalogControllerTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void catalogRequiresServiceAuthenticationAndReturnsOnlyActiveExternalActions() throws Exception {
        GateRegistry gate = mock(GateRegistry.class);
        NodeAvailability nodes = mock(NodeAvailability.class);
        ServiceTokenService tokens = mock(ServiceTokenService.class);
        UUID activeNode = UUID.randomUUID();
        UUID inactiveNode = UUID.randomUUID();
        NodeHandler handler = (input, context) -> mapper.createObjectNode();

        NodeManifest.Entry serviceAction = entry("sample.service-read",
            NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED);
        NodeManifest.Entry humanAction = entry("sample.human-read",
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED);
        when(gate.externalEntries()).thenReturn(List.of(
            new GateRegistry.RegisteredEntry(activeNode, "APP.sample", serviceAction, handler),
            new GateRegistry.RegisteredEntry(inactiveNode, "APP.sample", humanAction, handler)));
        when(nodes.isActive(activeNode)).thenReturn(true);
        when(nodes.isActive(inactiveNode)).thenReturn(false);

        GateActionCatalogController controller = new GateActionCatalogController(gate, nodes, tokens);
        MockHttpServletResponse response = new MockHttpServletResponse();
        var catalog = controller.list("Bearer service-token", response);

        verify(tokens).validate("Bearer service-token");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(catalog.schemaVersion()).isEqualTo(1);
        assertThat(catalog.actions()).hasSize(1);
        assertThat(catalog.actions().getFirst().action()).isEqualTo("sample.service-read");
        assertThat(catalog.actions().getFirst().requiresService()).isTrue();
        assertThat(catalog.actions().getFirst().requiresHuman()).isFalse();
    }

    @Test
    void missingServiceCredentialFailsBeforeReadingCatalog() {
        GateRegistry gate = mock(GateRegistry.class);
        NodeAvailability nodes = mock(NodeAvailability.class);
        ServiceTokenService tokens = mock(ServiceTokenService.class);
        doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED))
            .when(tokens).validate("");

        GateActionCatalogController controller = new GateActionCatalogController(gate, nodes, tokens);
        assertThatThrownBy(() -> controller.list(null, new MockHttpServletResponse()))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(gate, nodes);
    }

    private NodeManifest.Entry entry(String action, NodeManifest.Requirement service,
                                     NodeManifest.Requirement human) {
        var schema = mapper.createObjectNode().put("type", "object");
        return new NodeManifest.Entry(action, NodeManifest.Exposure.EXTERNAL, service, human,
            NodeManifest.Requirement.REQUIRED, schema, schema);
    }
}
