package io.framework.ai;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.ai.AiModelAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiPluginProviderTest {
    private final AiPluginProvider provider = new AiPluginProvider();
    private final InMemoryModels models = new InMemoryModels();
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (AiPluginProvider.SERVICE_MODEL.equals(serviceId))
                return (T) models;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesModelNode() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        Map<String, ?> handlers = byKey.get(AiPluginProvider.MODEL_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(AiPluginProvider.ACTION_MODEL_CREATE));
        assertTrue(handlers.containsKey(AiPluginProvider.ACTION_MODEL_UPDATE));
        assertTrue(handlers.containsKey(AiPluginProvider.ACTION_INVOCATION_ACCEPT));
        assertTrue(handlers.containsKey(AiPluginProvider.ACTION_INVOCATION_GET));
        assertTrue(handlers.containsKey(AiPluginProvider.ACTION_INVOCATION_CANCEL));
    }

    @Test
    void createsListsUpdatesAndDisablesModels() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(AiPluginProvider.ACTION_MODEL_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("modelId", "demo.gpt")
                .put("displayName", "Demo GPT")
                .put("providerRef", "openai.gpt-4o"), auth);
        assertEquals("ACTIVE", created.path("status").asText());
        assertEquals("openai.gpt-4o", created.path("providerRef").asText());

        var listed = handlers.get(AiPluginProvider.ACTION_MODEL_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated = handlers.get(AiPluginProvider.ACTION_MODEL_UPDATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("modelId", "demo.gpt")
                .put("displayName", "Demo GPT v2")
                .put("providerRef", "openai.gpt-4.1")
                .put("expectedRevision", 1), auth);
        assertEquals("Demo GPT v2", updated.path("displayName").asText());
        assertEquals("openai.gpt-4.1", updated.path("providerRef").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled = handlers.get(AiPluginProvider.ACTION_MODEL_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("modelId", "demo.gpt")
                .put("expectedRevision", 2), auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertEquals(0, handlers.get(AiPluginProvider.ACTION_MODEL_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth).path("items").size());
        assertFalse(handlers.get(AiPluginProvider.ACTION_MODEL_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("modelId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void acceptsAndGetsInvocations() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(AiPluginProvider.ACTION_MODEL_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("modelId", "demo.gpt")
                .put("displayName", "Demo GPT")
                .put("providerRef", "openai.gpt-4o"), auth);

        var accepted = handlers.get(AiPluginProvider.ACTION_INVOCATION_ACCEPT)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("invocationId", "inv_001")
                .put("modelId", "demo.gpt")
                .set("input", JsonNodeFactory.instance.objectNode().put("prompt", "hi")), auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("inv_001", accepted.path("invocationId").asText());
        assertEquals("ACCEPTED", accepted.path("status").asText());

        var got = handlers.get(AiPluginProvider.ACTION_INVOCATION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("invocationId", "inv_001"), auth);
        assertTrue(got.path("found").asBoolean());
        assertTrue(got.path("inputJson").asText().contains("\"prompt\""));

        assertFalse(handlers.get(AiPluginProvider.ACTION_INVOCATION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("invocationId", "missing"), auth)
            .path("found").asBoolean());

        var cancelled = handlers.get(AiPluginProvider.ACTION_INVOCATION_CANCEL)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("invocationId", "inv_001")
                .put("expectedRevision", 1), auth);
        assertTrue(cancelled.path("cancelled").asBoolean());
        assertEquals("FAILED", cancelled.path("status").asText());
        assertEquals("CANCELLED", cancelled.path("lastError").asText());
    }

    @Test
    void rejectsOversizedPromptOnAccept() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(AiPluginProvider.ACTION_MODEL_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("modelId", "demo.gpt")
                .put("displayName", "Demo")
                .put("providerRef", "local:echo"), auth);
        String oversized = "x".repeat(4_001);
        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(AiPluginProvider.ACTION_INVOCATION_ACCEPT)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("modelId", "demo.gpt")
                    .set("input", JsonNodeFactory.instance.objectNode().put("prompt", oversized)), auth));
    }

    @Test
    void rejectsAcceptOnInactiveModel() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(AiPluginProvider.ACTION_MODEL_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("modelId", "demo.disabled")
                .put("displayName", "Disabled")
                .put("providerRef", "noop"), auth);
        handlers.get(AiPluginProvider.ACTION_MODEL_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("modelId", "demo.disabled")
                .put("expectedRevision", 1), auth);

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(AiPluginProvider.ACTION_INVOCATION_ACCEPT)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("modelId", "demo.disabled"), auth));
    }

    private static final class InMemoryModels implements AiModelAccess {
        private final ConcurrentHashMap<String, Model> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Invocation> invocations = new ConcurrentHashMap<>();

        @Override
        public Model create(String modelId, String displayName, String providerRef) {
            Model model = new Model(modelId, displayName, providerRef, "ACTIVE", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            rows.put(modelId, model);
            return model;
        }

        @Override
        public Model update(String modelId, String displayName, String providerRef, long expectedRevision) {
            Model current = rows.get(modelId);
            if (current == null || current.revision() != expectedRevision
                || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Model revision conflict");
            Model next = new Model(current.modelId(), displayName, providerRef,
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(modelId, next);
            return next;
        }

        @Override
        public Model disable(String modelId, long expectedRevision) {
            Model current = rows.get(modelId);
            Model next = new Model(current.modelId(), current.displayName(), current.providerRef(),
                "DISABLED", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(modelId, next);
            return next;
        }

        @Override
        public List<Model> listActive() {
            return rows.values().stream().filter(model -> "ACTIVE".equals(model.status())).toList();
        }

        @Override
        public Optional<Model> find(String modelId) {
            return Optional.ofNullable(rows.get(modelId));
        }

        @Override
        public Optional<Model> findActive(String modelId) {
            return find(modelId).filter(model -> "ACTIVE".equals(model.status()));
        }

        @Override
        public Invocation appendAccepted(String invocationId, String modelId, String inputJson) {
            Invocation invocation = new Invocation(invocationId, modelId, inputJson, "ACCEPTED",
                null, null, 1L, OffsetDateTime.now(), OffsetDateTime.now());
            invocations.put(invocationId, invocation);
            return invocation;
        }

        @Override
        public Optional<Invocation> findInvocation(String invocationId) {
            return Optional.ofNullable(invocations.get(invocationId));
        }

        @Override
        public List<Invocation> listAccepted(int limit) {
            return invocations.values().stream()
                .filter(invocation -> "ACCEPTED".equals(invocation.status()))
                .limit(limit)
                .toList();
        }

        @Override
        public Invocation markCompleted(String invocationId, long expectedRevision, String outputJson) {
            Invocation current = invocations.get(invocationId);
            if (current == null || current.revision() != expectedRevision
                || !"ACCEPTED".equals(current.status()))
                throw new IllegalStateException("Invocation revision conflict");
            Invocation next = new Invocation(current.invocationId(), current.modelId(),
                current.inputJson(), "COMPLETED", outputJson, null, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            invocations.put(invocationId, next);
            return next;
        }

        @Override
        public Invocation markFailed(String invocationId, long expectedRevision, String error) {
            Invocation current = invocations.get(invocationId);
            if (current == null || current.revision() != expectedRevision
                || !"ACCEPTED".equals(current.status()))
                throw new IllegalStateException("Invocation revision conflict");
            Invocation next = new Invocation(current.invocationId(), current.modelId(),
                current.inputJson(), "FAILED", null, error, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            invocations.put(invocationId, next);
            return next;
        }
    }
}
