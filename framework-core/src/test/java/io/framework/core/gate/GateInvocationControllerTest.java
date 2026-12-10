package io.framework.core.gate;

import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

class GateInvocationControllerTest {
    @Test
    void forwardsIndependentCredentialsSeparatelyFromBusinessInput() throws Exception {
        var mapper = new ObjectMapper();
        var runtime = new GateRuntimeRegistry();
        var registry = new GateRegistry(runtime);
        var nodeId = UUID.randomUUID();
        var schema = mapper.createObjectNode().put("type", "object");
        var entry = new NodeManifest.Entry("demo.echo", NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.NOT_REQUIRED, schema, schema);
        Map<String, NodeHandler> handlers = Map.of("demo.echo", (input, context) -> mapper.createObjectNode()
            .put("serviceSeen", context.clientId() != null)
            .put("humanSeen", context.humanNodeId() != null));
        registry.register(new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry)), handlers);
        var dispatcher = new GateDispatcher(registry, (declaration, request) -> {
            assertThat(request.serviceAccessToken()).isEqualTo("Bearer service-token");
            assertThat(request.humanAccessToken()).isEqualTo("Bearer human-token");
            assertThat(request.input().has("clientSecret")).isFalse();
            return new AuthenticatedContext("verified-client", UUID.randomUUID(),
                UUID.randomUUID(), Map.of("appNodeId", UUID.randomUUID().toString()));
        }, ignored -> true);
        var controller = new GateInvocationController(dispatcher);
        var result = controller.invoke("Bearer service-token", "Bearer human-token",
            new GateInvocationController.InvocationBody("demo.echo", mapper.createObjectNode().put("value", 1)));
        assertThat(result.get("serviceSeen").asBoolean()).isTrue();
        assertThat(result.get("humanSeen").asBoolean()).isTrue();
    }
}
