package io.framework.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WorkflowPluginProviderTest {
    private final WorkflowPluginProvider provider = new WorkflowPluginProvider();
    private final InMemoryDefinitions definitions = new InMemoryDefinitions();
    private final PluginContext context =
            new PluginContext() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    if (WorkflowPluginProvider.SERVICE_DEFINITION.equals(serviceId))
                        return (T) definitions;
                    throw new IllegalStateException("unexpected " + serviceId);
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
    private final AuthenticatedContext auth =
            new AuthenticatedContext(
                    null,
                    null,
                    null,
                    Map.of(
                            CallerApps.ATTR_APP_NODE_ID,
                            UUID.fromString("aaaaaaaa-aaaa-bbbb-cccc-dddddddddddd").toString(),
                            CallerApps.ATTR_APP_CODE,
                            "demo.app"));

    @BeforeEach
    void enterAppScope() {
        AppScope.enter(auth);
    }

    @AfterEach
    void clearAppScope() {
        AppScope.clear();
    }

    @Test
    void contributesDefinitionNode() {
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(
                                Collectors.toMap(
                                        NodeContribution::contributionKey, Function.identity()));
        Map<?, ?> handlers =
                byKey.get(WorkflowPluginProvider.DEFINITION_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_DEFINITION_CREATE));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_INSTANCE_START));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_TASK_COMPLETE));
        assertTrue(handlers.containsKey(WorkflowPluginProvider.ACTION_INSTANCE_STEPS));
    }

    @Test
    void createsListsUpdatesAndDisablesDefinitions() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created =
                handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("definitionId", "demo.onboard")
                                        .put("displayName", "Onboard"),
                                auth);
        assertEquals("ACTIVE", created.path("status").asText());
        assertTrue(created.path("graphJson").asText().contains("START"));

        var listed =
                handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());

        var updated =
                handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_UPDATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("definitionId", "demo.onboard")
                                        .put("displayName", "Onboard v2")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("Onboard v2", updated.path("displayName").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled =
                handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_DISABLE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("definitionId", "demo.onboard")
                                        .put("expectedRevision", 2),
                                auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertFalse(
                handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("definitionId", "missing"),
                                auth)
                        .path("found")
                        .asBoolean());
    }

    @Test
    void acceptsInstanceStartAndGet() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("definitionId", "demo.onboard")
                                .put("displayName", "Onboard"),
                        auth);
        var started =
                handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_START)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("instanceId", "wf_1")
                                        .put("definitionId", "demo.onboard")
                                        .put("businessKey", "case-1")
                                        .set(
                                                "input",
                                                JsonNodeFactory.instance.objectNode().put("x", 1)),
                                auth);
        assertTrue(started.path("accepted").asBoolean());
        assertEquals("ACCEPTED", started.path("status").asText());

        var got =
                handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_GET)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("instanceId", "wf_1"),
                                auth);
        assertTrue(got.path("found").asBoolean());
        assertEquals("case-1", got.path("businessKey").asText());
    }

    @Test
    void cancelsAcceptedInstance() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(WorkflowPluginProvider.ACTION_DEFINITION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("definitionId", "demo.cancel")
                                .put("displayName", "Cancel"),
                        auth);
        handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_START)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("instanceId", "wf_cancel")
                                .put("definitionId", "demo.cancel"),
                        auth);
        var cancelled =
                handlers.get(WorkflowPluginProvider.ACTION_INSTANCE_CANCEL)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("instanceId", "wf_cancel")
                                        .put("expectedRevision", 1)
                                        .set(
                                                "reason",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("by", "ops")),
                                auth);
        assertTrue(cancelled.path("found").asBoolean());
        assertEquals("CANCELLED", cancelled.path("status").asText());
    }

    @Test
    void rejectsOpenTaskAndFailsInstance() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        definitions.instances.put(
                "demo.app\0wf_rej",
                new WorkflowDefinitionAccess.Instance(
                        "wf_rej",
                        "demo.onboard",
                        "demo.app",
                        "k",
                        "{}",
                        "WAITING",
                        "approve",
                        "{}",
                        null,
                        1,
                        null,
                        2L,
                        now,
                        now));
        definitions.tasks.add(
                new WorkflowDefinitionAccess.Task(
                        "task_1",
                        "wf_rej",
                        "demo.app",
                        "approve",
                        "OPEN",
                        "user:a",
                        null,
                        now,
                        null));
        var rejected =
                handlers.get(WorkflowPluginProvider.ACTION_TASK_REJECT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("taskId", "task_1")
                                        .set(
                                                "reason",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("why", "no")),
                                auth);
        assertEquals("FAILED", rejected.path("status").asText());
    }

    private static final class InMemoryDefinitions implements WorkflowDefinitionAccess {
        private final ConcurrentHashMap<String, Definition> rows = new ConcurrentHashMap<>();
        final ConcurrentHashMap<String, Instance> instances = new ConcurrentHashMap<>();
        private final List<Step> steps = new ArrayList<>();
        final List<Task> tasks = new ArrayList<>();

        private static String key(String owner, String id) {
            return owner + "\0" + id;
        }

        private static String owner(String ownerAppCode) {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        }

        @Override
        public Definition create(
                String definitionId, String displayName, String graphJson, String ownerAppCode) {
            String o = owner(ownerAppCode);
            String graph =
                    graphJson == null || graphJson.isBlank() ? DEFAULT_GRAPH_JSON : graphJson;
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Definition definition =
                    new Definition(definitionId, displayName, o, "ACTIVE", graph, 1, 1L, now, now);
            rows.put(key(o, definitionId), definition);
            return definition;
        }

        @Override
        public Definition update(
                String definitionId,
                String displayName,
                String graphJson,
                long expectedRevision,
                String ownerAppCode) {
            String o = owner(ownerAppCode);
            Definition current = rows.get(key(o, definitionId));
            String graph =
                    graphJson == null || graphJson.isBlank() ? current.graphJson() : graphJson;
            int graphVersion =
                    graph.equals(current.graphJson())
                            ? current.graphVersion()
                            : current.graphVersion() + 1;
            Definition next =
                    new Definition(
                            current.definitionId(),
                            displayName,
                            o,
                            "ACTIVE",
                            graph,
                            graphVersion,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, definitionId), next);
            return next;
        }

        @Override
        public Definition disable(String definitionId, long expectedRevision, String ownerAppCode) {
            String o = owner(ownerAppCode);
            Definition current = rows.get(key(o, definitionId));
            Definition next =
                    new Definition(
                            current.definitionId(),
                            current.displayName(),
                            o,
                            "DISABLED",
                            current.graphJson(),
                            current.graphVersion(),
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            rows.put(key(o, definitionId), next);
            return next;
        }

        @Override
        public List<Definition> listActive() {
            return listActive(null);
        }

        @Override
        public List<Definition> listActive(String ownerAppCode) {
            String filter =
                    ownerAppCode == null || ownerAppCode.isBlank()
                            ? (AppScope.isBound() ? AppScope.requireOwnerAppCode() : null)
                            : owner(ownerAppCode);
            return rows.values().stream()
                    .filter(d -> "ACTIVE".equals(d.status()))
                    .filter(d -> filter == null || filter.equals(d.ownerAppCode()))
                    .toList();
        }

        @Override
        public Optional<Definition> find(String definitionId, String ownerAppCode) {
            return Optional.ofNullable(rows.get(key(owner(ownerAppCode), definitionId)));
        }

        @Override
        public Optional<Definition> findActive(String definitionId, String ownerAppCode) {
            return find(definitionId, ownerAppCode).filter(d -> "ACTIVE".equals(d.status()));
        }

        @Override
        public Instance appendAccepted(
                String instanceId,
                String definitionId,
                String ownerAppCode,
                String businessKey,
                String inputJson) {
            String o = owner(ownerAppCode);
            Definition definition = findActive(definitionId, o).orElseThrow();
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            Instance instance =
                    new Instance(
                            instanceId,
                            definitionId,
                            o,
                            businessKey,
                            inputJson,
                            "ACCEPTED",
                            null,
                            inputJson,
                            definition.graphJson(),
                            definition.graphVersion(),
                            null,
                            1L,
                            now,
                            now);
            instances.put(key(o, instanceId), instance);
            return instance;
        }

        @Override
        public Optional<Instance> findInstance(String instanceId, String ownerAppCode) {
            return Optional.ofNullable(instances.get(key(owner(ownerAppCode), instanceId)));
        }

        @Override
        public List<Instance> listAccepted(int limit) {
            return List.of();
        }

        @Override
        public Optional<Instance> claimRunning(
                String instanceId,
                String ownerAppCode,
                long expectedRevision,
                OffsetDateTime now,
                int leaseSeconds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance markWaiting(
                String instanceId,
                String ownerAppCode,
                long expectedRevision,
                String currentNodeId,
                String contextJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance markCompleted(
                String instanceId, String ownerAppCode, long expectedRevision, String contextJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance markFailed(
                String instanceId, String ownerAppCode, long expectedRevision, String detail) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance resumeRunning(
                String instanceId,
                String ownerAppCode,
                long expectedRevision,
                String currentNodeId,
                String contextJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance advanceNode(
                String instanceId,
                String ownerAppCode,
                long expectedRevision,
                String currentNodeId,
                String contextJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Step appendStep(
                String stepId,
                String instanceId,
                String ownerAppCode,
                String nodeId,
                String nodeType,
                String status,
                String detailJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Step> listSteps(String instanceId, String ownerAppCode, int limit) {
            return steps;
        }

        @Override
        public Task appendTask(
                String taskId,
                String instanceId,
                String ownerAppCode,
                String nodeId,
                String assigneeRef) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Task completeTask(String taskId, String ownerAppCode, String outputJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance completeTaskAndContinue(
                String taskId, String ownerAppCode, String outputJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance rejectTaskAndFail(String taskId, String ownerAppCode, String reasonJson) {
            String o = owner(ownerAppCode);
            Task task =
                    tasks.stream()
                            .filter(t -> t.taskId().equals(taskId) && o.equals(t.ownerAppCode()))
                            .findFirst()
                            .orElseThrow(() -> new IllegalStateException("Task not found"));
            Task rejected =
                    new Task(
                            task.taskId(),
                            task.instanceId(),
                            o,
                            task.nodeId(),
                            "REJECTED",
                            task.assigneeRef(),
                            reasonJson,
                            task.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            tasks.removeIf(t -> t.taskId().equals(taskId) && o.equals(t.ownerAppCode()));
            tasks.add(rejected);
            Instance current = instances.get(key(o, task.instanceId()));
            Instance failed =
                    new Instance(
                            current.instanceId(),
                            current.definitionId(),
                            o,
                            current.businessKey(),
                            current.inputJson(),
                            "FAILED",
                            current.currentNodeId(),
                            current.contextJson(),
                            current.graphJson(),
                            current.graphVersion(),
                            null,
                            current.revision() + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            instances.put(key(o, failed.instanceId()), failed);
            return failed;
        }

        @Override
        public Instance cancelInstance(
                String instanceId, String ownerAppCode, long expectedRevision, String reasonJson) {
            String o = owner(ownerAppCode);
            Instance current = instances.get(key(o, instanceId));
            if (current == null || current.revision() != expectedRevision)
                throw new IllegalStateException("Instance revision conflict");
            Instance cancelled =
                    new Instance(
                            current.instanceId(),
                            current.definitionId(),
                            o,
                            current.businessKey(),
                            current.inputJson(),
                            "CANCELLED",
                            current.currentNodeId(),
                            current.contextJson(),
                            current.graphJson(),
                            current.graphVersion(),
                            null,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            instances.put(key(o, instanceId), cancelled);
            return cancelled;
        }

        @Override
        public List<Task> listOpenTasksCreatedBefore(OffsetDateTime cutoff, int limit) {
            return tasks.stream()
                    .filter(t -> "OPEN".equals(t.status()) && t.createdAt().isBefore(cutoff))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Optional<Task> findTask(String taskId, String ownerAppCode) {
            return Optional.empty();
        }

        @Override
        public Optional<Task> findOpenTask(String instanceId, String nodeId, String ownerAppCode) {
            return Optional.empty();
        }

        @Override
        public List<Task> listTasks(String instanceId, String ownerAppCode, int limit) {
            return tasks;
        }
    }
}
