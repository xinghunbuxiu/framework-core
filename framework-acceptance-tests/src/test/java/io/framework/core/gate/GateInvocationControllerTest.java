package io.framework.core.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class GateInvocationControllerTest {
    @Test
    void forwardsIndependentCredentialsSeparatelyFromBusinessInput() throws Exception {
        var mapper = new ObjectMapper();
        var runtime = new GateRuntimeRegistry();
        var registry = new GateRegistry(runtime);
        var nodeId = UUID.randomUUID();
        var schema = mapper.createObjectNode().put("type", "object");
        var entry =
                new NodeManifest.Entry(
                        "demo.echo",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        schema,
                        schema);
        Map<String, NodeHandler> handlers =
                Map.of(
                        "demo.echo",
                        (input, context) ->
                                mapper.createObjectNode()
                                        .put("serviceSeen", context.clientId() != null)
                                        .put("humanSeen", context.humanNodeId() != null));
        registry.register(
                new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry)), handlers);
        UUID requestedCorrelationId = UUID.randomUUID();
        AtomicReference<UUID> observedCorrelationId = new AtomicReference<>();
        var dispatcher =
                new GateDispatcher(
                        registry,
                        (declaration, request) -> {
                            observedCorrelationId.set(request.correlationId());
                            assertThat(request.serviceAccessToken())
                                    .isEqualTo("Bearer service-token");
                            assertThat(request.humanAccessToken()).isEqualTo("Bearer human-token");
                            assertThat(request.delegatedHumanAssertion()).isNull();
                            assertThat(request.input().has("clientSecret")).isFalse();
                            assertThat(request.correlationId()).isNotNull();
                            return new AuthenticatedContext(
                                    "verified-client",
                                    UUID.randomUUID(),
                                    UUID.randomUUID(),
                                    Map.of("appNodeId", UUID.randomUUID().toString()));
                        },
                        ignored -> true);
        var controller = new GateInvocationController(dispatcher);
        var response = mock(HttpServletResponse.class);
        var result =
                controller.invoke(
                        "Bearer service-token",
                        "Bearer human-token",
                        null,
                        requestedCorrelationId.toString(),
                        new GateInvocationController.InvocationBody(
                                "demo.echo", mapper.createObjectNode().put("value", 1)),
                        response);
        org.mockito.Mockito.verify(response)
                .setHeader(
                        org.mockito.ArgumentMatchers.eq("X-Correlation-ID"),
                        org.mockito.ArgumentMatchers.eq(requestedCorrelationId.toString()));
        assertThat(observedCorrelationId.get()).isEqualTo(requestedCorrelationId);
        assertThatThrownBy(
                        () ->
                                controller.invoke(
                                        "Bearer service-token",
                                        "Bearer human-token",
                                        null,
                                        "not-a-uuid",
                                        new GateInvocationController.InvocationBody(
                                                "demo.echo", mapper.createObjectNode()),
                                        response))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(result.get("serviceSeen").asBoolean()).isTrue();
        assertThat(result.get("humanSeen").asBoolean()).isTrue();
    }
}
