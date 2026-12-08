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
    void forwardsAuthorizationHeaderSeparatelyFromBusinessInput() throws Exception {
        var mapper = new ObjectMapper();
        var runtime = new GateRuntimeRegistry();
        var registry = new GateRegistry(runtime);
        var nodeId = UUID.randomUUID();
        var schema = mapper.createObjectNode().put("type", "object");
        var entry = new NodeManifest.Entry("demo.echo", NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
            NodeManifest.Requirement.NOT_REQUIRED, schema, schema);
        Map<String, NodeHandler> handlers = Map.of("demo.echo", (input, context) -> mapper.createObjectNode()
            .put("tokenSeen", context.clientId() != null));
        registry.register(new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry)), handlers);
        var dispatcher = new GateDispatcher(registry, (declaration, request) -> {
            assertThat(request.accessToken()).isEqualTo("Bearer signed-token");
            assertThat(request.input().has("clientSecret")).isFalse();
            return new AuthenticatedContext("verified-client", UUID.randomUUID(), null, Map.of());
        }, ignored -> true);
        var controller = new GateInvocationController(dispatcher);
        var result = controller.invoke("Bearer signed-token",
            new GateInvocationController.InvocationBody("demo.echo", mapper.createObjectNode().put("value", 1)));
        assertThat(result.get("tokenSeen").asBoolean()).isTrue();
    }
}
