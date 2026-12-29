package io.framework.core.gate;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class GateRegistryTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @AfterEach
    void clearAppScope() {
        AppScope.clear();
    }

    @Test
    void bindsAppScopeDuringDispatchAndClearsAfter() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        AtomicReference<String> seenOwner = new AtomicReference<>();
        registry.register(
                new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry("demo.echo"))),
                Map.of(
                        "demo.echo",
                        (input, context) -> {
                            seenOwner.set(AppScope.requireOwnerAppCode());
                            return input;
                        }));
        GateDispatcher dispatcher =
                new GateDispatcher(
                        registry,
                        (declaration, request) ->
                                new AuthenticatedContext(
                                        "client",
                                        UUID.randomUUID(),
                                        null,
                                        Map.of(
                                                CallerApps.ATTR_APP_NODE_ID,
                                                        "aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd",
                                                CallerApps.ATTR_APP_CODE, "demo.app")),
                        ignored -> true);
        dispatcher.dispatch(
                new InvocationRequest(
                        "demo.echo",
                        mapper.readTree("{\"message\":\"hello\"}"),
                        "Bearer token",
                        null,
                        null,
                        UUID.randomUUID()));
        assertThat(seenOwner).hasValue("demo.app");
        assertThat(AppScope.isBound()).isFalse();
    }

    @Test
    void dispatchWithoutCallerAppDoesNotInheritAmbientScopeAndRestoresIt() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        AtomicReference<Boolean> boundInHandler = new AtomicReference<>();
        registry.register(
                new NodeManifest("1", nodeId, "APP.DEMO", List.of(entry("demo.unbound"))),
                Map.of(
                        "demo.unbound",
                        (input, context) -> {
                            boundInHandler.set(AppScope.isBound());
                            return input;
                        }));
        GateDispatcher dispatcher =
                new GateDispatcher(
                        registry,
                        (declaration, request) ->
                                new AuthenticatedContext("admin", null, null, Map.of()),
                        ignored -> true);
        AppScope.enter(new io.framework.api.app.CallerApp(UUID.randomUUID(), "ambient.app"));

        dispatcher.dispatch(
                new InvocationRequest(
                        "demo.unbound",
                        mapper.readTree("{}"),
                        null,
                        null,
                        null,
                        UUID.randomUUID()));

        assertThat(boundInHandler).hasValue(false);
        assertThat(AppScope.requireOwnerAppCode()).isEqualTo("ambient.app");
    }

    @Test
    void nestedDispatchRestoresOuterCallerApp() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        AtomicReference<GateDispatcher> dispatcherRef = new AtomicReference<>();
        List<String> observedOwners = new ArrayList<>();
        registry.register(
                new NodeManifest(
                        "1", nodeId, "APP.DEMO", List.of(entry("demo.outer"), entry("demo.inner"))),
                Map.of(
                        "demo.outer",
                                (input, context) -> {
                                    observedOwners.add(AppScope.requireOwnerAppCode());
                                    dispatcherRef
                                            .get()
                                            .dispatch(
                                                    new InvocationRequest(
                                                            "demo.inner",
                                                            input,
                                                            null,
                                                            null,
                                                            null,
                                                            UUID.randomUUID()));
                                    observedOwners.add(AppScope.requireOwnerAppCode());
                                    return input;
                                },
                        "demo.inner",
                                (input, context) -> {
                                    observedOwners.add(AppScope.requireOwnerAppCode());
                                    return input;
                                }));
        GateDispatcher dispatcher =
                new GateDispatcher(
                        registry,
                        (declaration, request) -> {
                            String owner =
                                    "demo.outer".equals(request.action())
                                            ? "outer.app"
                                            : "inner.app";
                            return new AuthenticatedContext(
                                    "client",
                                    UUID.randomUUID(),
                                    null,
                                    Map.of(
                                            CallerApps.ATTR_APP_NODE_ID,
                                            UUID.randomUUID().toString(),
                                            CallerApps.ATTR_APP_CODE,
                                            owner));
                        },
                        ignored -> true);
        dispatcherRef.set(dispatcher);

        dispatcher.dispatch(
                new InvocationRequest(
                        "demo.outer", mapper.readTree("{}"), null, null, null, UUID.randomUUID()));

        assertThat(observedOwners).containsExactly("outer.app", "inner.app", "outer.app");
        assertThat(AppScope.isBound()).isFalse();
    }

    @Test
    void registersAndUnregistersAllEntriesForANode() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        var entry = entry("demo.echo");
        registry.register(
                new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry)),
                Map.of("demo.echo", (input, context) -> input));
        assertThat(registry.find("demo.echo")).isNotNull();
        assertThat(registry.entryCount()).isEqualTo(1);
        registry.unregister(nodeId);
        assertThat(registry.find("demo.echo")).isNull();
        assertThat(registry.entryCount()).isZero();
    }

    @Test
    void rejectsDuplicateActionWithoutPublishingPartialManifest() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID first = UUID.randomUUID();
        registry.register(
                new NodeManifest("1", first, "APP.ONE", java.util.List.of(entry("demo.read"))),
                Map.of("demo.read", (input, context) -> input));
        UUID second = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                registry.register(
                                        new NodeManifest(
                                                "1",
                                                second,
                                                "APP.TWO",
                                                java.util.List.of(
                                                        entry("demo.write"), entry("demo.read"))),
                                        Map.of(
                                                "demo.write",
                                                (input, context) -> input,
                                                "demo.read",
                                                (input, context) -> input)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(registry.find("demo.write")).isNull();
        assertThat(registry.entryCount()).isEqualTo(1);
    }

    @Test
    void rejectsInvalidManifestAndMismatchedHandlerSet() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                registry.register(
                                        new NodeManifest(
                                                "2",
                                                nodeId,
                                                "APP.DEMO",
                                                java.util.List.of(entry("demo.call"))),
                                        Map.of("demo.call", (input, context) -> input)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                registry.register(
                                        new NodeManifest(
                                                "1",
                                                nodeId,
                                                "APP.DEMO",
                                                java.util.List.of(entry("demo.call"))),
                                        Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(registry.entryCount()).isZero();
    }

    @Test
    void dispatcherValidatesInputAuthenticatesAndValidatesOutput() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        AtomicInteger authCalls = new AtomicInteger();
        registry.register(
                new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry("demo.echo"))),
                Map.of("demo.echo", (input, context) -> input));
        InvocationSecurity security =
                (declaration, request) -> {
                    authCalls.incrementAndGet();
                    return new AuthenticatedContext("client", UUID.randomUUID(), null, Map.of());
                };
        GateDispatcher dispatcher = new GateDispatcher(registry, security, ignored -> true);
        var output =
                dispatcher.dispatch(
                        new InvocationRequest(
                                "demo.echo",
                                mapper.readTree("{\"message\":\"hello\"}"),
                                "Bearer token",
                                null,
                                null,
                                UUID.randomUUID()));
        assertThat(output.get("message").asText()).isEqualTo("hello");
        assertThat(authCalls).hasValue(1);

        assertThatThrownBy(
                        () ->
                                dispatcher.dispatch(
                                        new InvocationRequest(
                                                "demo.echo",
                                                mapper.readTree("{\"unexpected\":true}"),
                                                "Bearer token",
                                                null,
                                                null,
                                                UUID.randomUUID())))
                .isInstanceOf(GateDispatcher.ContractViolationException.class);
        assertThat(authCalls).hasValue(1);
    }

    @Test
    void rejectsUnknownAndInternalOnlyEntriesBeforeAuthentication() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        var internal =
                new NodeManifest.Entry(
                        "demo.internal",
                        NodeManifest.Exposure.INTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        schema(),
                        schema());
        registry.register(
                new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(internal)),
                Map.of("demo.internal", (input, context) -> input));
        AtomicInteger authCalls = new AtomicInteger();
        GateDispatcher dispatcher =
                new GateDispatcher(
                        registry,
                        (declaration, request) -> {
                            authCalls.incrementAndGet();
                            return new AuthenticatedContext("client", null, null, Map.of());
                        },
                        ignored -> true);
        assertThatThrownBy(
                        () ->
                                dispatcher.dispatch(
                                        new InvocationRequest(
                                                "missing.entry",
                                                mapper.readTree("{}"),
                                                null,
                                                null,
                                                null,
                                                UUID.randomUUID())))
                .isInstanceOf(GateDispatcher.UnknownEntryException.class);
        assertThatThrownBy(
                        () ->
                                dispatcher.dispatch(
                                        new InvocationRequest(
                                                "demo.internal",
                                                mapper.readTree("{}"),
                                                null,
                                                null,
                                                null,
                                                UUID.randomUUID())))
                .isInstanceOf(GateDispatcher.EntryNotExposedException.class);
        assertThat(authCalls).hasValue(0);
    }

    @Test
    void authPolicyRegistryMaintainsIndependentManifestProjection() throws Exception {
        GateRuntimeRegistry runtime = new GateRuntimeRegistry();
        AuthPolicyRegistry authPolicies = new AuthPolicyRegistry(runtime);
        GateRegistry registry = new GateRegistry(runtime);
        UUID nodeId = UUID.randomUUID();
        var declaration = entry("demo.secure");
        var manifest = new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(declaration));

        registry.register(manifest, Map.of("demo.secure", (input, context) -> input));
        assertThat(registry.find("demo.secure")).isNotNull();
        assertThat(authPolicies.find("demo.secure")).isNotNull();
        assertThat(authPolicies.find("demo.secure").nodeId()).isEqualTo(nodeId);
        assertThat(authPolicies.find("demo.secure").clientAuthentication())
                .isEqualTo(NodeManifest.Requirement.REQUIRED);
        assertThat(authPolicies.policyCount()).isEqualTo(1);

        registry.unregister(nodeId);
        assertThat(registry.find("demo.secure")).isNull();
        assertThat(authPolicies.find("demo.secure")).isNull();
        assertThat(authPolicies.policyCount()).isZero();
    }

    @Test
    void rejectsDispatchWhenRegisteredNodeIsNotActive() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        registry.register(
                new NodeManifest(
                        "1", nodeId, "APP.DEMO", java.util.List.of(entry("demo.archived"))),
                Map.of("demo.archived", (input, context) -> input));
        AtomicInteger authCalls = new AtomicInteger();
        GateDispatcher dispatcher =
                new GateDispatcher(
                        registry,
                        (declaration, request) -> {
                            authCalls.incrementAndGet();
                            return new AuthenticatedContext(null, null, null, Map.of());
                        },
                        ignored -> false);

        assertThatThrownBy(
                        () ->
                                dispatcher.dispatch(
                                        new InvocationRequest(
                                                "demo.archived",
                                                mapper.readTree("{}"),
                                                null,
                                                null,
                                                null,
                                                UUID.randomUUID())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Target Node is not active");
        assertThat(authCalls).hasValue(0);
    }

    @Test
    void unregisterRejectsNewCallsAndWaitsForAdmittedInvocationLeases() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        registry.register(
                new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry("demo.drain"))),
                Map.of("demo.drain", (input, context) -> input));

        var admitted = registry.acquire("demo.drain");
        assertThat(admitted).isNotNull();
        assertThat(admitted.entry().nodeId()).isEqualTo(nodeId);

        registry.unregister(nodeId);

        assertThat(registry.acquire("demo.drain")).isNull();
        assertThat(registry.awaitDrained(nodeId, Duration.ZERO)).isFalse();

        admitted.close();
        admitted.close();
        assertThat(registry.awaitDrained(nodeId, Duration.ofMillis(10))).isTrue();
        assertThat(registry.entryCount()).isZero();
    }

    @Test
    void invocationLeaseIsReleasedWhenNodeHandlerThrows() throws Exception {
        GateRegistry registry = new GateRegistry(new GateRuntimeRegistry());
        UUID nodeId = UUID.randomUUID();
        registry.register(
                new NodeManifest("1", nodeId, "APP.DEMO", java.util.List.of(entry("demo.failure"))),
                Map.of(
                        "demo.failure",
                        (input, context) -> {
                            throw new IllegalStateException("handler failure");
                        }));
        GateDispatcher dispatcher =
                new GateDispatcher(
                        registry,
                        (declaration, request) ->
                                new AuthenticatedContext(
                                        "client", UUID.randomUUID(), null, Map.of()),
                        ignored -> true);

        assertThatThrownBy(
                        () ->
                                dispatcher.dispatch(
                                        new InvocationRequest(
                                                "demo.failure",
                                                mapper.readTree("{}"),
                                                null,
                                                null,
                                                null,
                                                UUID.randomUUID())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("handler failure");

        registry.unregister(nodeId);
        assertThat(registry.awaitDrained(nodeId, Duration.ofMillis(10))).isTrue();
    }

    @Test
    void publishesAllPluginNodeContributionsInOneBatch() throws Exception {
        GateRuntimeRegistry runtime = new GateRuntimeRegistry();
        GateRegistry registry = new GateRegistry(runtime);
        UUID firstNode = UUID.randomUUID();
        UUID secondNode = UUID.randomUUID();

        registry.registerBatch(
                java.util.List.of(
                        new GateRegistry.NodeRegistration(
                                new NodeManifest(
                                        "1",
                                        firstNode,
                                        "APP.DEMO",
                                        java.util.List.of(entry("demo.first"))),
                                Map.of("demo.first", (input, context) -> input)),
                        new GateRegistry.NodeRegistration(
                                new NodeManifest(
                                        "1",
                                        secondNode,
                                        "APP.DEMO",
                                        java.util.List.of(entry("demo.second"))),
                                Map.of("demo.second", (input, context) -> input))));

        assertThat(registry.find("demo.first")).isNotNull();
        assertThat(registry.find("demo.second")).isNotNull();
        assertThat(runtime.findPolicy("demo.first")).isNotNull();
        assertThat(runtime.findPolicy("demo.second")).isNotNull();
        assertThat(registry.entryCount()).isEqualTo(2);
    }

    @Test
    void rejectsCrossContributionDuplicateWithoutPublishingAnyNode() throws Exception {
        GateRuntimeRegistry runtime = new GateRuntimeRegistry();
        GateRegistry registry = new GateRegistry(runtime);
        UUID firstNode = UUID.randomUUID();
        UUID secondNode = UUID.randomUUID();

        assertThatThrownBy(
                        () ->
                                registry.registerBatch(
                                        java.util.List.of(
                                                new GateRegistry.NodeRegistration(
                                                        new NodeManifest(
                                                                "1",
                                                                firstNode,
                                                                "APP.DEMO",
                                                                java.util.List.of(
                                                                        entry("demo.shared"))),
                                                        Map.of(
                                                                "demo.shared",
                                                                (input, context) -> input)),
                                                new GateRegistry.NodeRegistration(
                                                        new NodeManifest(
                                                                "1",
                                                                secondNode,
                                                                "APP.DEMO",
                                                                java.util.List.of(
                                                                        entry("demo.shared"))),
                                                        Map.of(
                                                                "demo.shared",
                                                                (input, context) -> input)))))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(registry.entryCount()).isZero();
        assertThat(registry.find("demo.shared")).isNull();
        assertThat(runtime.findPolicy("demo.shared")).isNull();
    }

    @Test
    void unregistersEveryPluginNodeContributionInOneBatchAndDrainsThem() throws Exception {
        GateRuntimeRegistry runtime = new GateRuntimeRegistry();
        GateRegistry registry = new GateRegistry(runtime);
        UUID firstNode = UUID.randomUUID();
        UUID secondNode = UUID.randomUUID();
        registry.registerBatch(
                java.util.List.of(
                        new GateRegistry.NodeRegistration(
                                new NodeManifest(
                                        "1",
                                        firstNode,
                                        "APP.DEMO",
                                        java.util.List.of(entry("demo.batch.one"))),
                                Map.of("demo.batch.one", (input, context) -> input)),
                        new GateRegistry.NodeRegistration(
                                new NodeManifest(
                                        "1",
                                        secondNode,
                                        "APP.DEMO",
                                        java.util.List.of(entry("demo.batch.two"))),
                                Map.of("demo.batch.two", (input, context) -> input))));
        var firstLease = registry.acquire("demo.batch.one");
        var secondLease = registry.acquire("demo.batch.two");

        registry.unregisterBatch(java.util.List.of(firstNode, secondNode));

        assertThat(registry.acquire("demo.batch.one")).isNull();
        assertThat(registry.acquire("demo.batch.two")).isNull();
        assertThat(registry.find("demo.batch.one")).isNull();
        assertThat(registry.find("demo.batch.two")).isNull();
        assertThat(runtime.findPolicy("demo.batch.one")).isNull();
        assertThat(runtime.findPolicy("demo.batch.two")).isNull();
        assertThat(registry.awaitDrained(firstNode, Duration.ZERO)).isFalse();
        assertThat(registry.awaitDrained(secondNode, Duration.ZERO)).isFalse();

        firstLease.close();
        secondLease.close();
        assertThat(registry.awaitDrained(firstNode, Duration.ofMillis(10))).isTrue();
        assertThat(registry.awaitDrained(secondNode, Duration.ofMillis(10))).isTrue();
    }

    private NodeManifest.Entry entry(String action) throws Exception {
        return new NodeManifest.Entry(
                action,
                NodeManifest.Exposure.EXTERNAL,
                NodeManifest.Requirement.REQUIRED,
                NodeManifest.Requirement.NOT_REQUIRED,
                NodeManifest.Requirement.REQUIRED,
                schema(),
                schema());
    }

    private com.fasterxml.jackson.databind.JsonNode schema() throws Exception {
        return mapper.readTree(
                "{\"type\":\"object\",\"additionalProperties\":false,\"properties\":{\"message\":{\"type\":\"string\"}}}");
    }
}
