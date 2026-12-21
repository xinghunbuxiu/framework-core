package io.framework.workflow;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.workflow.WorkflowDefinitionAccess;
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

class WorkflowPluginProviderTest {
    private final WorkflowPluginProvider provider = new WorkflowPluginProvider();
    private final InMemoryDefinitions definitions = new InMemoryDefinitions();
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (WorkflowPluginProvider.SERVICE_DEFINITION.equals(serviceId))
                return (T) definitions;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesDefinitionNode() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        Map<String, ?> handlers = byKey.get(WorkflowPluginProvider.DEFINITION_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_DEFINITION_CREATE));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_DEFINITION_UPDATE));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_INSTANCE_START));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_INSTANCE_GET));
    }

    @Test
    void createsListsUpdatesAndDisablesDefinitions() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("definitionId", "demo.onboard")
                .put("displayName", "Onboard"), auth);
        assertEquals("ACTIVE", created.path("status").asText());

        var listed = handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated = handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_UPDATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("definitionId", "demo.onboard")
                .put("displayName", "Onboard v2")
                .put("expectedRevision", 1), auth);
        assertEquals("Onboard v2", updated.path("displayName").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled = handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("definitionId", "demo.onboard")
                .put("expectedRevision", 2), auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertEquals(0, handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth).path("items").size());
        assertFalse(handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("definitionId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void startsAndGetsAcceptedInstances() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("definitionId", "demo.onboard")
                .put("displayName", "Onboard"), auth);

        var started = handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_START)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("instanceId", "wf_001")
                .put("definitionId", "demo.onboard")
                .put("businessKey", "order:42")
                .set("input", JsonNodeFactory.instance.objectNode().put("step", "a")), auth);
        assertTrue(started.path("accepted").asBoolean());
        assertEquals("wf_001", started.path("instanceId").asText());
        assertEquals("ACCEPTED", started.path("status").asText());

        var got = handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("instanceId", "wf_001"), auth);
        assertTrue(got.path("found").asBoolean());
        assertEquals("order:42", got.path("businessKey").asText());
        assertTrue(got.path("inputJson").asText().contains("\"step\""));

        assertFalse(handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("instanceId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void rejectsStartOnInactiveDefinition() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("definitionId", "demo.disabled")
                .put("displayName", "Disabled"), auth);
        handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("definitionId", "demo.disabled")
                .put("expectedRevision", 1), auth);

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_START)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("definitionId", "demo.disabled"), auth));
    }

    private static final class InMemoryDefinitions implements WorkflowDefinitionAccess {
        private final ConcurrentHashMap<String, Definition> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Instance> instances = new ConcurrentHashMap<>();

        @Override
        public Definition create(String definitionId, String displayName) {
            Definition definition = new Definition(definitionId, displayName, "ACTIVE", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            rows.put(definitionId, definition);
            return definition;
        }

        @Override
        public Definition update(String definitionId, String displayName, long expectedRevision) {
            Definition current = rows.get(definitionId);
            if (current == null || current.revision() != expectedRevision
                || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Definition revision conflict");
            Definition next = new Definition(current.definitionId(), displayName,
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(definitionId, next);
            return next;
        }

        @Override
        public Definition disable(String definitionId, long expectedRevision) {
            Definition current = rows.get(definitionId);
            Definition next = new Definition(current.definitionId(), current.displayName(),
                "DISABLED", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(definitionId, next);
            return next;
        }

        @Override
        public List<Definition> listActive() {
            return rows.values().stream().filter(d -> "ACTIVE".equals(d.status())).toList();
        }

        @Override
        public Optional<Definition> find(String definitionId) {
            return Optional.ofNullable(rows.get(definitionId));
        }

        @Override
        public Optional<Definition> findActive(String definitionId) {
            return find(definitionId).filter(d -> "ACTIVE".equals(d.status()));
        }

        @Override
        public Instance appendAccepted(
            String instanceId,
            String definitionId,
            String businessKey,
            String inputJson
        ) {
            Instance instance = new Instance(
                instanceId, definitionId, businessKey, inputJson, "ACCEPTED", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            instances.put(instanceId, instance);
            return instance;
        }

        @Override
        public Optional<Instance> findInstance(String instanceId) {
            return Optional.ofNullable(instances.get(instanceId));
        }

        @Override
        public List<Instance> listAccepted(int limit) {
            return instances.values().stream()
                .filter(instance -> "ACCEPTED".equals(instance.status()))
                .limit(limit)
                .toList();
        }

        @Override
        public Instance markCompleted(String instanceId, long expectedRevision) {
            return transition(instanceId, expectedRevision, "COMPLETED");
        }

        @Override
        public Instance markFailed(String instanceId, long expectedRevision) {
            return transition(instanceId, expectedRevision, "FAILED");
        }

        private Instance transition(String instanceId, long expectedRevision, String status) {
            Instance current = instances.get(instanceId);
            Instance next = new Instance(current.instanceId(), current.definitionId(),
                current.businessKey(), current.inputJson(), status, expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            instances.put(instanceId, next);
            return next;
        }
    }
}
