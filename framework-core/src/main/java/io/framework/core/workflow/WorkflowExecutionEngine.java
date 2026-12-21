package io.framework.core.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import io.framework.core.event.EventGateInvoker;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * 最小节点执行引擎：顺序 PASS、XOR 分支、HUMAN 等待、可选 Gate 唤起（ADR-0133）。
 */
@Component
public class WorkflowExecutionEngine {
    private static final int MAX_NODE_VISITS = 50;

    private final WorkflowDefinitionAccess definitions;
    private final EventGateInvoker gateInvoker;
    private final ObjectMapper mapper;

    public WorkflowExecutionEngine(
        WorkflowDefinitionAccess definitions,
        EventGateInvoker gateInvoker,
        ObjectMapper mapper
    ) {
        this.definitions = definitions;
        this.gateInvoker = gateInvoker;
        this.mapper = mapper;
    }

    public WorkflowDefinitionAccess.Instance runUntilWaitOrEnd(WorkflowDefinitionAccess.Instance running) {
        String graphJson = running.graphJson();
        if (graphJson == null || graphJson.isBlank()) {
            graphJson = definitions.find(running.definitionId())
                .map(WorkflowDefinitionAccess.Definition::graphJson)
                .orElseThrow(() -> new IllegalStateException(
                    "definition missing: " + running.definitionId()));
        }
        WorkflowGraph graph = WorkflowGraph.parse(mapper, graphJson);
        JsonNode context = readContext(running);
        String nodeId = running.currentNodeId() == null || running.currentNodeId().isBlank()
            ? graph.start().id()
            : running.currentNodeId();
        WorkflowDefinitionAccess.Instance cursor = running;
        for (int visit = 0; visit < MAX_NODE_VISITS; visit++) {
            WorkflowGraph.Node node = graph.require(nodeId);
            switch (node.type()) {
                case WorkflowCodes.NODE_START -> {
                    definitions.appendStep(
                        "step_" + UUID.randomUUID(), cursor.instanceId(), node.id(), node.type(),
                        WorkflowCodes.STEP_OK, "{\"visit\":\"start\"}");
                    nodeId = graph.soleOutgoing(node.id());
                    cursor = definitions.advanceNode(
                        cursor.instanceId(), cursor.revision(), nodeId, writeContext(context));
                }
                case WorkflowCodes.NODE_PASS -> {
                    if (node.actionId() != null && !node.actionId().isBlank())
                        gateInvoker.invoke(node.actionId(), context, UUID.randomUUID());
                    definitions.appendStep(
                        "step_" + UUID.randomUUID(), cursor.instanceId(), node.id(), node.type(),
                        WorkflowCodes.STEP_OK,
                        node.actionId() == null ? "{\"pass\":true}"
                            : "{\"actionId\":\"" + node.actionId() + "\"}");
                    nodeId = graph.soleOutgoing(node.id());
                    cursor = definitions.advanceNode(
                        cursor.instanceId(), cursor.revision(), nodeId, writeContext(context));
                }
                case WorkflowCodes.NODE_XOR -> {
                    String next = graph.chooseXor(node.id(), context);
                    definitions.appendStep(
                        "step_" + UUID.randomUUID(), cursor.instanceId(), node.id(), node.type(),
                        WorkflowCodes.STEP_OK, "{\"next\":\"" + next + "\"}");
                    nodeId = next;
                    cursor = definitions.advanceNode(
                        cursor.instanceId(), cursor.revision(), nodeId, writeContext(context));
                }
                case WorkflowCodes.NODE_HUMAN -> {
                    Optional<WorkflowDefinitionAccess.Task> open =
                        definitions.findOpenTask(cursor.instanceId(), node.id());
                    if (open.isPresent()) {
                        definitions.appendStep(
                            "step_" + UUID.randomUUID(), cursor.instanceId(), node.id(), node.type(),
                            WorkflowCodes.STEP_WAITING, "{\"taskId\":\"" + open.get().taskId() + "\"}");
                        return definitions.markWaiting(
                            cursor.instanceId(), cursor.revision(), node.id(), writeContext(context));
                    }
                    Optional<WorkflowDefinitionAccess.Task> completed = definitions.listTasks(
                            cursor.instanceId(), 50).stream()
                        .filter(task -> node.id().equals(task.nodeId())
                            && WorkflowCodes.TASK_COMPLETED.equals(task.status()))
                        .findFirst();
                    if (completed.isEmpty()) {
                        WorkflowDefinitionAccess.Task task = definitions.appendTask(
                            "task_" + UUID.randomUUID(),
                            cursor.instanceId(),
                            node.id(),
                            node.assigneeRef());
                        definitions.appendStep(
                            "step_" + UUID.randomUUID(), cursor.instanceId(), node.id(), node.type(),
                            WorkflowCodes.STEP_WAITING, "{\"taskId\":\"" + task.taskId() + "\"}");
                        return definitions.markWaiting(
                            cursor.instanceId(), cursor.revision(), node.id(), writeContext(context));
                    }
                    if (completed.get().outputJson() != null && !completed.get().outputJson().isBlank())
                        context = merge(context, completed.get().outputJson());
                    definitions.appendStep(
                        "step_" + UUID.randomUUID(), cursor.instanceId(), node.id(), node.type(),
                        WorkflowCodes.STEP_OK, "{\"taskId\":\"" + completed.get().taskId() + "\"}");
                    nodeId = graph.soleOutgoing(node.id());
                    cursor = definitions.advanceNode(
                        cursor.instanceId(), cursor.revision(), nodeId, writeContext(context));
                }
                case WorkflowCodes.NODE_END -> {
                    definitions.appendStep(
                        "step_" + UUID.randomUUID(), cursor.instanceId(), node.id(), node.type(),
                        WorkflowCodes.STEP_OK, "{\"visit\":\"end\"}");
                    return definitions.markCompleted(
                        cursor.instanceId(), cursor.revision(), writeContext(context));
                }
                default -> throw new IllegalStateException("Unsupported node type: " + node.type());
            }
        }
        throw new IllegalStateException("Workflow node visit budget exceeded");
    }

    public WorkflowDefinitionAccess.Instance completeHumanTask(String taskId, String outputJson) {
        WorkflowDefinitionAccess.Task task = definitions.completeTask(taskId, outputJson);
        WorkflowDefinitionAccess.Instance waiting = definitions.findInstance(task.instanceId())
            .orElseThrow(() -> new IllegalStateException("instance missing"));
        if (!WorkflowCodes.INSTANCE_WAITING.equals(waiting.status()))
            throw new IllegalStateException("instance is not WAITING");
        JsonNode context = merge(readContext(waiting), outputJson == null ? "{}" : outputJson);
        WorkflowDefinitionAccess.Instance resumed = definitions.resumeRunning(
            waiting.instanceId(), waiting.revision(), waiting.currentNodeId(), writeContext(context));
        return runUntilWaitOrEnd(resumed);
    }

    private JsonNode readContext(WorkflowDefinitionAccess.Instance instance) {
        String raw = instance.contextJson() == null || instance.contextJson().isBlank()
            ? (instance.inputJson() == null || instance.inputJson().isBlank() ? "{}" : instance.inputJson())
            : instance.contextJson();
        try {
            JsonNode node = mapper.readTree(raw);
            return node.isObject() ? node : mapper.createObjectNode();
        } catch (Exception exception) {
            throw new IllegalStateException("Invalid contextJson", exception);
        }
    }

    private String writeContext(JsonNode context) {
        try {
            return mapper.writeValueAsString(context);
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot serialize context", exception);
        }
    }

    private JsonNode merge(JsonNode base, String overlayJson) {
        try {
            JsonNode overlay = mapper.readTree(overlayJson == null || overlayJson.isBlank() ? "{}" : overlayJson);
            if (!base.isObject())
                return overlay;
            ObjectNode copy = ((ObjectNode) base).deepCopy();
            if (overlay.isObject())
                overlay.fields().forEachRemaining(entry -> copy.set(entry.getKey(), entry.getValue()));
            return copy;
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid task outputJson", exception);
        }
    }
}
