package io.framework.workflow.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.gate.ServiceActionInvoker;
import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WorkflowExecutionEngineTest {

    @Test
    void walksDefaultStartToEndAndCompletes() {
        InMemoryDefinitions definitions =
                new InMemoryDefinitions(WorkflowDefinitionAccess.DEFAULT_GRAPH_JSON);
        WorkflowExecutionEngine engine =
                engine(
                        definitions,
                        mock(ServiceActionInvoker.class),
                        mock(PluginRuntimeAccess.class),
                        mock(PluginRuntimeAccess.class));
        WorkflowDefinitionAccess.Instance running = definitions.seedRunning("wf_1", "{}");

        WorkflowDefinitionAccess.Instance done = engine.runUntilWaitOrEnd(running);

        assertEquals(WorkflowCodes.INSTANCE_COMPLETED, done.status());
        assertEquals(2, definitions.steps.size());
        assertEquals(WorkflowCodes.NODE_START, definitions.steps.get(0).nodeType());
        assertEquals(WorkflowCodes.NODE_END, definitions.steps.get(1).nodeType());
    }

    @Test
    void xorChoosesMatchingEdge() {
        String graph =
                """
            {"nodes":[
              {"id":"start","type":"START"},
              {"id":"gate","type":"XOR"},
              {"id":"yes","type":"PASS"},
              {"id":"no","type":"PASS"},
              {"id":"end","type":"END"}
            ],"edges":[
              {"from":"start","to":"gate"},
              {"from":"gate","to":"yes","when":{"path":"approved","equals":true}},
              {"from":"gate","to":"no"},
              {"from":"yes","to":"end"},
              {"from":"no","to":"end"}
            ]}
            """;
        InMemoryDefinitions definitions = new InMemoryDefinitions(graph);
        WorkflowExecutionEngine engine =
                engine(
                        definitions,
                        mock(ServiceActionInvoker.class),
                        mock(PluginRuntimeAccess.class),
                        mock(PluginRuntimeAccess.class));
        WorkflowDefinitionAccess.Instance running =
                definitions.seedRunning("wf_xor", "{\"approved\":true}");

        WorkflowDefinitionAccess.Instance done = engine.runUntilWaitOrEnd(running);

        assertEquals(WorkflowCodes.INSTANCE_COMPLETED, done.status());
        assertEquals(1, definitions.steps.stream().filter(s -> "yes".equals(s.nodeId())).count());
        assertEquals(0, definitions.steps.stream().filter(s -> "no".equals(s.nodeId())).count());
    }

    @Test
    void humanWaitsThenCompletesAfterTask() {
        String graph =
                """
            {"nodes":[
              {"id":"start","type":"START"},
              {"id":"approve","type":"HUMAN","assigneeRef":"user:boss"},
              {"id":"end","type":"END"}
            ],"edges":[
              {"from":"start","to":"approve"},
              {"from":"approve","to":"end"}
            ]}
            """;
        InMemoryDefinitions definitions = new InMemoryDefinitions(graph);
        WorkflowExecutionEngine engine =
                engine(
                        definitions,
                        mock(ServiceActionInvoker.class),
                        mock(PluginRuntimeAccess.class),
                        mock(PluginRuntimeAccess.class));
        WorkflowDefinitionAccess.Instance running = definitions.seedRunning("wf_human", "{}");

        WorkflowDefinitionAccess.Instance waiting = engine.runUntilWaitOrEnd(running);
        assertEquals(WorkflowCodes.INSTANCE_WAITING, waiting.status());
        assertEquals(1, definitions.tasks.size());
        String taskId = definitions.tasks.get(0).taskId();

        WorkflowDefinitionAccess.Instance done =
                engine.completeHumanTask(
                        taskId,
                        "demo.app",
                        JsonNodeFactory.instance.objectNode().put("approved", true).toString());
        assertEquals(WorkflowCodes.INSTANCE_COMPLETED, done.status());
    }

    @Test
    void passWithActionIdInvokesGate() {
        String graph =
                """
            {"nodes":[
              {"id":"start","type":"START"},
              {"id":"work","type":"PASS","actionId":"demo.action.run"},
              {"id":"end","type":"END"}
            ],"edges":[
              {"from":"start","to":"work"},
              {"from":"work","to":"end"}
            ]}
            """;
        InMemoryDefinitions definitions = new InMemoryDefinitions(graph);
        ServiceActionInvoker gate = mock(ServiceActionInvoker.class);
        WorkflowExecutionEngine engine =
                engine(
                        definitions,
                        gate,
                        mock(PluginRuntimeAccess.class),
                        mock(PluginRuntimeAccess.class));
        WorkflowDefinitionAccess.Instance running = definitions.seedRunning("wf_gate", "{\"n\":1}");

        engine.runUntilWaitOrEnd(running);

        verify(gate).invoke(eq("demo.action.run"), any(), any());
    }

    @Test
    void messageNodeAppendsAcceptedMessaging() {
        String graph =
                """
            {"nodes":[
              {"id":"start","type":"START"},
              {"id":"notify","type":"MESSAGE","actionId":"ch.inapp","assigneeRef":"user:alice"},
              {"id":"end","type":"END"}
            ],"edges":[
              {"from":"start","to":"notify"},
              {"from":"notify","to":"end"}
            ]}
            """;
        InMemoryDefinitions definitions = new InMemoryDefinitions(graph);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.messaging")).thenReturn(true);
        PluginRuntimeAccess services = mock(PluginRuntimeAccess.class);
        MessagingChannelAccess channels = mock(MessagingChannelAccess.class);
        when(services.resolve(
                        eq(MessagingChannelAccess.SERVICE_ID),
                        eq(MessagingChannelAccess.CONTRACT_VERSION),
                        eq(MessagingChannelAccess.class)))
                .thenReturn(Optional.of(channels));
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        when(channels.findActive("ch.inapp"))
                .thenReturn(
                        Optional.of(
                                new MessagingChannelAccess.Channel(
                                        "ch.inapp",
                                        MessagingChannelAccess.KIND_IN_APP,
                                        "InApp",
                                        "demo.app",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        when(channels.appendAccepted(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString()))
                .thenAnswer(invocation -> null);

        WorkflowExecutionEngine engine =
                engine(definitions, mock(ServiceActionInvoker.class), lifecycle, services);
        WorkflowDefinitionAccess.Instance done =
                engine.runUntilWaitOrEnd(definitions.seedRunning("wf_msg", "{\"hello\":true}"));

        assertEquals(WorkflowCodes.INSTANCE_COMPLETED, done.status());
        verify(channels)
                .appendAccepted(
                        anyString(),
                        eq("ch.inapp"),
                        eq("demo.app"),
                        eq("user:alice"),
                        eq("workflow:wf_msg"),
                        anyString());
        assertTrue(
                definitions.steps.stream()
                        .anyMatch(s -> WorkflowCodes.NODE_MESSAGE.equals(s.nodeType())));
    }

    private static WorkflowExecutionEngine engine(
            WorkflowDefinitionAccess definitions,
            ServiceActionInvoker gate,
            PluginRuntimeAccess lifecycle,
            PluginRuntimeAccess services) {
        return new WorkflowExecutionEngine(
                definitions, gate, lifecycle, services, new ObjectMapper());
    }

    private static final class InMemoryDefinitions implements WorkflowDefinitionAccess {
        private static final String OWNER = "demo.app";
        private final String graphJson;
        private Instance instance;
        private final AtomicLong revision = new AtomicLong(1);
        final List<Step> steps = new ArrayList<>();
        final List<Task> tasks = new ArrayList<>();

        InMemoryDefinitions(String graphJson) {
            this.graphJson = graphJson;
        }

        Instance seedRunning(String instanceId, String contextJson) {
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            instance =
                    new Instance(
                            instanceId,
                            "demo.flow",
                            OWNER,
                            null,
                            contextJson,
                            WorkflowCodes.INSTANCE_RUNNING,
                            "start",
                            contextJson,
                            graphJson,
                            1,
                            null,
                            1L,
                            now,
                            now);
            revision.set(1);
            return instance;
        }

        @Override
        public Definition create(
                String definitionId, String displayName, String graphJson, String ownerAppCode) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Definition update(
                String definitionId,
                String displayName,
                String graphJson,
                long expectedRevision,
                String ownerAppCode) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Definition disable(String definitionId, long expectedRevision, String ownerAppCode) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Definition> listActive() {
            return List.of();
        }

        @Override
        public List<Definition> listActive(String ownerAppCode) {
            return List.of();
        }

        @Override
        public Optional<Definition> find(String definitionId, String ownerAppCode) {
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            return Optional.of(
                    new Definition(
                            definitionId,
                            "Demo",
                            OWNER,
                            WorkflowCodes.STATUS_ACTIVE,
                            graphJson,
                            1,
                            1L,
                            now,
                            now));
        }

        @Override
        public Optional<Definition> findActive(String definitionId, String ownerAppCode) {
            return find(definitionId, ownerAppCode);
        }

        @Override
        public Instance appendAccepted(
                String instanceId,
                String definitionId,
                String ownerAppCode,
                String businessKey,
                String inputJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Instance> findInstance(String instanceId, String ownerAppCode) {
            return Optional.ofNullable(instance);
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
        public Instance markFailed(
                String instanceId, String ownerAppCode, long expectedRevision, String detail) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Step> listSteps(String instanceId, String ownerAppCode, int limit) {
            return steps;
        }

        @Override
        public Optional<Task> findTask(String taskId, String ownerAppCode) {
            return tasks.stream()
                    .filter(
                            task ->
                                    task.taskId().equals(taskId)
                                            && OWNER.equals(task.ownerAppCode()))
                    .findFirst();
        }

        @Override
        public Instance advanceNode(
                String instanceId,
                String ownerAppCode,
                long expectedRevision,
                String currentNodeId,
                String contextJson) {
            return replace(WorkflowCodes.INSTANCE_RUNNING, currentNodeId, contextJson);
        }

        @Override
        public Instance markWaiting(
                String instanceId,
                String ownerAppCode,
                long expectedRevision,
                String currentNodeId,
                String contextJson) {
            return replace(WorkflowCodes.INSTANCE_WAITING, currentNodeId, contextJson);
        }

        @Override
        public Instance markCompleted(
                String instanceId, String ownerAppCode, long expectedRevision, String contextJson) {
            return replace(WorkflowCodes.INSTANCE_COMPLETED, "end", contextJson);
        }

        @Override
        public Instance resumeRunning(
                String instanceId,
                String ownerAppCode,
                long expectedRevision,
                String currentNodeId,
                String contextJson) {
            return replace(WorkflowCodes.INSTANCE_RUNNING, currentNodeId, contextJson);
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
            Step step =
                    new Step(
                            stepId,
                            instanceId,
                            OWNER,
                            nodeId,
                            nodeType,
                            status,
                            detailJson,
                            OffsetDateTime.now(ZoneOffset.UTC));
            steps.add(step);
            return step;
        }

        @Override
        public Task appendTask(
                String taskId,
                String instanceId,
                String ownerAppCode,
                String nodeId,
                String assigneeRef) {
            Task task =
                    new Task(
                            taskId,
                            instanceId,
                            OWNER,
                            nodeId,
                            WorkflowCodes.TASK_OPEN,
                            assigneeRef,
                            null,
                            OffsetDateTime.now(ZoneOffset.UTC),
                            null);
            tasks.add(task);
            return task;
        }

        @Override
        public Optional<Task> findOpenTask(String instanceId, String nodeId, String ownerAppCode) {
            return tasks.stream()
                    .filter(
                            task ->
                                    task.instanceId().equals(instanceId)
                                            && task.nodeId().equals(nodeId)
                                            && OWNER.equals(task.ownerAppCode())
                                            && WorkflowCodes.TASK_OPEN.equals(task.status()))
                    .findFirst();
        }

        @Override
        public List<Task> listTasks(String instanceId, String ownerAppCode, int limit) {
            return tasks.stream()
                    .filter(
                            task ->
                                    task.instanceId().equals(instanceId)
                                            && OWNER.equals(task.ownerAppCode()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Task completeTask(String taskId, String ownerAppCode, String outputJson) {
            for (int i = 0; i < tasks.size(); i++) {
                Task task = tasks.get(i);
                if (task.taskId().equals(taskId)
                        && OWNER.equals(task.ownerAppCode())
                        && WorkflowCodes.TASK_OPEN.equals(task.status())) {
                    Task done =
                            new Task(
                                    task.taskId(),
                                    task.instanceId(),
                                    OWNER,
                                    task.nodeId(),
                                    WorkflowCodes.TASK_COMPLETED,
                                    task.assigneeRef(),
                                    outputJson,
                                    task.createdAt(),
                                    OffsetDateTime.now(ZoneOffset.UTC));
                    tasks.set(i, done);
                    return done;
                }
            }
            throw new IllegalStateException("Task not open");
        }

        @Override
        public Instance completeTaskAndContinue(
                String taskId, String ownerAppCode, String outputJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance rejectTaskAndFail(String taskId, String ownerAppCode, String reasonJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Instance cancelInstance(
                String instanceId, String ownerAppCode, long expectedRevision, String reasonJson) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Task> listOpenTasksCreatedBefore(OffsetDateTime cutoff, int limit) {
            return List.of();
        }

        private Instance replace(String status, String nodeId, String contextJson) {
            long next = revision.incrementAndGet();
            instance =
                    new Instance(
                            instance.instanceId(),
                            instance.definitionId(),
                            OWNER,
                            instance.businessKey(),
                            instance.inputJson(),
                            status,
                            nodeId,
                            contextJson,
                            instance.graphJson(),
                            instance.graphVersion(),
                            null,
                            next,
                            instance.createdAt(),
                            OffsetDateTime.now(ZoneOffset.UTC));
            return instance;
        }
    }
}
