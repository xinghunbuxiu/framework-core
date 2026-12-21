package io.framework.workflow;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        Map<?, ?> handlers = byKey.get(WorkflowPluginProvider.DEFINITION_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_DEFINITION_CREATE));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_INSTANCE_START));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_TASK_COMPLETE));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_INSTANCE_STEPS));
    }

    @Test
    void createsListsUpdatesAndDisablesDefinitions() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("definitionId", "demo.onboard")
                .put("displayName", "Onboard"), auth);
        assertEquals("ACTIVE", created.path("status").asText());
        assertTrue(created.path("graphJson").asText().contains("START"));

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
        assertFalse(handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("definitionId", "missing"), auth)
            .path("found").asBoolean());
    }

    @Test
    void acceptsInstanceStartAndGet() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("definitionId", "demo.onboard")
                .put("displayName", "Onboard"), auth);
        var started = handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_START)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("instanceId", "wf_1")
                .put("definitionId", "demo.onboard")
                .put("businessKey", "case-1")
                .set("input", JsonNodeFactory.instance.objectNode().put("x", 1)), auth);
        assertTrue(started.path("accepted").asBoolean());
        assertEquals("ACCEPTED", started.path("status").asText());

        var got = handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_GET)
            .handle(JsonNodeFactory.instance.objectNode().put("instanceId", "wf_1"), auth);
        assertTrue(got.path("found").asBoolean());
        assertEquals("case-1", got.path("businessKey").asText());
    }

    private static final class InMemoryDefinitions implements WorkflowDefinitionAccess {
        private final ConcurrentHashMap<String, Definition> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Instance> instances = new ConcurrentHashMap<>();
        private final List<Step> steps = new ArrayList<>();
        private final List<Task> tasks = new ArrayList<>();

        @Override
        public Definition create(String definitionId, String displayName, String graphJson) {
            String graph = graphJson == null || graphJson.isBlank() ? DEFAULT_GRAPH_JSON : graphJson;
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Definition definition = new Definition(
                definitionId, displayName, "ACTIVE", graph, 1, 1L, now, now);
            rows.put(definitionId, definition);
            return definition;
        }

        @Override
        public Definition update(
            String definitionId, String displayName, String graphJson, long expectedRevision
        ) {
            Definition current = rows.get(definitionId);
            String graph = graphJson == null || graphJson.isBlank() ? current.graphJson() : graphJson;
            int graphVersion = graph.equals(current.graphJson())
                ? current.graphVersion() : current.graphVersion() + 1;
            Definition next = new Definition(
                current.definitionId(), displayName, "ACTIVE", graph, graphVersion,
                expectedRevision + 1, current.createdAt(), OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(definitionId, next);
            return next;
        }

        @Override
        public Definition disable(String definitionId, long expectedRevision) {
            Definition current = rows.get(definitionId);
            Definition next = new Definition(
                current.definitionId(), current.displayName(), "DISABLED", current.graphJson(),
                current.graphVersion(), expectedRevision + 1, current.createdAt(),
                OffsetDateTime.now(ZoneOffset.UTC));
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
            String instanceId, String definitionId, String businessKey, String inputJson
        ) {
            Definition definition = findActive(definitionId).orElseThrow();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Instance instance = new Instance(
                instanceId, definitionId, businessKey, inputJson, "ACCEPTED",
                null, inputJson, definition.graphJson(), definition.graphVersion(), null,
                1L, now, now);
            instances.put(instanceId, instance);
            return instance;
        }

        @Override
        public Optional<Instance> findInstance(String instanceId) {
            return Optional.ofNullable(instances.get(instanceId));
        }

        @Override public List<Instance> listAccepted(int limit) { return List.of(); }
        @Override public Optional<Instance> claimRunning(
            String instanceId, long expectedRevision, OffsetDateTime now, int leaseSeconds
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public Instance markWaiting(
            String instanceId, long expectedRevision, String currentNodeId, String contextJson
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public Instance markCompleted(
            String instanceId, long expectedRevision, String contextJson
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public Instance markFailed(String instanceId, long expectedRevision, String detail) {
            throw new UnsupportedOperationException();
        }
        @Override public Instance resumeRunning(
            String instanceId, long expectedRevision, String currentNodeId, String contextJson
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public Instance advanceNode(
            String instanceId, long expectedRevision, String currentNodeId, String contextJson
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public Step appendStep(
            String stepId, String instanceId, String nodeId, String nodeType, String status, String detailJson
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public List<Step> listSteps(String instanceId, int limit) { return steps; }
        @Override public Task appendTask(
            String taskId, String instanceId, String nodeId, String assigneeRef
        ) {
            throw new UnsupportedOperationException();
        }
        @Override public Task completeTask(String taskId, String outputJson) {
            throw new UnsupportedOperationException();
        }
        @Override public Instance completeTaskAndContinue(String taskId, String outputJson) {
            throw new UnsupportedOperationException();
        }
        @Override public Optional<Task> findTask(String taskId) { return Optional.empty(); }
        @Override public Optional<Task> findOpenTask(String instanceId, String nodeId) {
            return Optional.empty();
        }
        @Override public List<Task> listTasks(String instanceId, int limit) { return tasks; }
    }
}
