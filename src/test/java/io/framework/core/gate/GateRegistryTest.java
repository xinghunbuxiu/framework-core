package io.framework.core.gate;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;

class GateRegistryTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void registersAndUnregistersAllEntriesForANode() throws Exception {
        GateRegistry registry = new GateRegistry();
        UUID nodeId = UUID.randomUUID();
        var entry = entry("demo.echo");
        registry.register(new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry)),
            Map.of("demo.echo", (input, context) -> input));
        assertThat(registry.find("demo.echo")).isNotNull();
        assertThat(registry.entryCount()).isEqualTo(1);
        registry.unregister(nodeId);
        assertThat(registry.find("demo.echo")).isNull();
        assertThat(registry.entryCount()).isZero();
    }

    @Test
    void rejectsDuplicateActionWithoutPublishingPartialManifest() throws Exception {
        GateRegistry registry = new GateRegistry();
        UUID first = UUID.randomUUID();
        registry.register(new NodeManifest("1", first, "APP.ONE", java.util.List.of(entry("demo.read"))),
            Map.of("demo.read", (input, context) -> input));
        UUID second = UUID.randomUUID();
        assertThatThrownBy(() -> registry.register(
            new NodeManifest("1", second, "APP.TWO", java.util.List.of(entry("demo.write"), entry("demo.read"))),
            Map.of("demo.write", (input, context) -> input, "demo.read", (input, context) -> input)))
            .isInstanceOf(IllegalStateException.class);
        assertThat(registry.find("demo.write")).isNull();
        assertThat(registry.entryCount()).isEqualTo(1);
    }

    @Test
    void rejectsInvalidManifestAndMismatchedHandlerSet() throws Exception {
        GateRegistry registry = new GateRegistry();
        UUID nodeId = UUID.randomUUID();
        assertThatThrownBy(() -> registry.register(
            new NodeManifest("2", nodeId, "APP.DEMO", java.util.List.of(entry("demo.call"))),
            Map.of("demo.call", (input, context) -> input)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry.register(
            new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry("demo.call"))),
            Map.of()))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(registry.entryCount()).isZero();
    }

    @Test
    void dispatcherValidatesInputAuthenticatesAndValidatesOutput() throws Exception {
        GateRegistry registry = new GateRegistry();
        UUID nodeId = UUID.randomUUID();
        AtomicInteger authCalls = new AtomicInteger();
        registry.register(new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry("demo.echo"))),
            Map.of("demo.echo", (input, context) -> input));
        InvocationSecurity security = (declaration, request) -> {
            authCalls.incrementAndGet();
            return new AuthenticatedContext("client", UUID.randomUUID(), null, Map.of());
        };
        GateDispatcher dispatcher = new GateDispatcher(registry, security);
        var output = dispatcher.dispatch(new InvocationRequest("demo.echo",
            mapper.readTree("{\"message\":\"hello\"}"), "client", "secret", null));
        assertThat(output.get("message").asText()).isEqualTo("hello");
        assertThat(authCalls).hasValue(1);

        assertThatThrownBy(() -> dispatcher.dispatch(new InvocationRequest("demo.echo",
            mapper.readTree("{\"unexpected\":true}"), "client", "secret", null)))
            .isInstanceOf(GateDispatcher.ContractViolationException.class);
        assertThat(authCalls).hasValue(1);
    }

    @Test
    void rejectsUnknownAndInternalOnlyEntriesBeforeAuthentication() throws Exception {
        GateRegistry registry = new GateRegistry();
        UUID nodeId = UUID.randomUUID();
        var internal = new NodeManifest.Entry("demo.internal", NodeManifest.Exposure.INTERNAL,
            NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
            NodeManifest.Requirement.REQUIRED, schema(), schema());
        registry.register(new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(internal)),
            Map.of("demo.internal", (input, context) -> input));
        AtomicInteger authCalls = new AtomicInteger();
        GateDispatcher dispatcher = new GateDispatcher(registry, (declaration, request) -> {
            authCalls.incrementAndGet();
            return new AuthenticatedContext("client", null, null, Map.of());
        });
        assertThatThrownBy(() -> dispatcher.dispatch(new InvocationRequest("missing.entry", mapper.readTree("{}"), null, null, null)))
            .isInstanceOf(GateDispatcher.UnknownEntryException.class);
        assertThatThrownBy(() -> dispatcher.dispatch(new InvocationRequest("demo.internal", mapper.readTree("{}"), null, null, null)))
            .isInstanceOf(GateDispatcher.EntryNotExposedException.class);
        assertThat(authCalls).hasValue(0);
    }

    private NodeManifest.Entry entry(String action) throws Exception {
        return new NodeManifest.Entry(action, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.NOT_REQUIRED,
            NodeManifest.Requirement.REQUIRED, schema(), schema());
    }

    private com.fasterxml.jackson.databind.JsonNode schema() throws Exception {
        return mapper.readTree("{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"message\":{\"type\":\"string\"}}}");
    }
}
