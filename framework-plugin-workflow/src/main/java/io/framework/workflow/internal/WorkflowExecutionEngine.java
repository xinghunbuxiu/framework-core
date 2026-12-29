package io.framework.workflow.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.gate.ServiceActionInvoker;
import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 最小节点执行引擎：PASS/XOR/HUMAN/MESSAGE + 可选 Gate（ADR-0133/0145）。 */
@Component
public class WorkflowExecutionEngine {
    private static final int MAX_NODE_VISITS = 50;
    private static final String MESSAGING_PLUGIN_ID = "io.framework.messaging";

    private final WorkflowDefinitionAccess definitions;
    private final ServiceActionInvoker gateInvoker;
    private final PluginRuntimeAccess exclusiveHostStores;
    private final PluginRuntimeAccess services;
    private final ObjectMapper mapper;

    public WorkflowExecutionEngine(
            WorkflowDefinitionAccess definitions,
            ServiceActionInvoker gateInvoker,
            PluginRuntimeAccess exclusiveHostStores,
            PluginRuntimeAccess services,
            ObjectMapper mapper) {
        this.definitions = definitions;
        this.gateInvoker = gateInvoker;
        this.exclusiveHostStores = exclusiveHostStores;
        this.services = services;
        this.mapper = mapper;
    }

    public WorkflowDefinitionAccess.Instance runUntilWaitOrEnd(
            WorkflowDefinitionAccess.Instance running) {
        String owner = running.ownerAppCode();
        String graphJson = running.graphJson();
        if (graphJson == null || graphJson.isBlank()) {
            graphJson =
                    definitions
                            .find(running.definitionId(), owner)
                            .map(WorkflowDefinitionAccess.Definition::graphJson)
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "definition missing: "
                                                            + running.definitionId()));
        }
        WorkflowGraph graph = WorkflowGraph.parse(mapper, graphJson);
        JsonNode context = readContext(running);
        String nodeId =
                running.currentNodeId() == null || running.currentNodeId().isBlank()
                        ? graph.start().id()
                        : running.currentNodeId();
        WorkflowDefinitionAccess.Instance cursor = running;
        for (int visit = 0; visit < MAX_NODE_VISITS; visit++) {
            WorkflowGraph.Node node = graph.require(nodeId);
            switch (node.type()) {
                case WorkflowCodes.NODE_START -> {
                    definitions.appendStep(
                            "step_" + UUID.randomUUID(),
                            cursor.instanceId(),
                            owner,
                            node.id(),
                            node.type(),
                            WorkflowCodes.STEP_OK,
                            "{\"visit\":\"start\"}");
                    nodeId = graph.soleOutgoing(node.id());
                    cursor =
                            definitions.advanceNode(
                                    cursor.instanceId(),
                                    owner,
                                    cursor.revision(),
                                    nodeId,
                                    writeContext(context));
                }
                case WorkflowCodes.NODE_PASS -> {
                    if (node.actionId() != null && !node.actionId().isBlank())
                        gateInvoker.invoke(node.actionId(), context, UUID.randomUUID());
                    definitions.appendStep(
                            "step_" + UUID.randomUUID(),
                            cursor.instanceId(),
                            owner,
                            node.id(),
                            node.type(),
                            WorkflowCodes.STEP_OK,
                            node.actionId() == null
                                    ? "{\"pass\":true}"
                                    : "{\"actionId\":\"" + node.actionId() + "\"}");
                    nodeId = graph.soleOutgoing(node.id());
                    cursor =
                            definitions.advanceNode(
                                    cursor.instanceId(),
                                    owner,
                                    cursor.revision(),
                                    nodeId,
                                    writeContext(context));
                }
                case WorkflowCodes.NODE_MESSAGE -> {
                    String messageId = sendMessage(node, cursor.instanceId(), context);
                    definitions.appendStep(
                            "step_" + UUID.randomUUID(),
                            cursor.instanceId(),
                            owner,
                            node.id(),
                            node.type(),
                            WorkflowCodes.STEP_OK,
                            "{\"messageId\":\""
                                    + messageId
                                    + "\",\"channelId\":\""
                                    + node.actionId()
                                    + "\"}");
                    nodeId = graph.soleOutgoing(node.id());
                    cursor =
                            definitions.advanceNode(
                                    cursor.instanceId(),
                                    owner,
                                    cursor.revision(),
                                    nodeId,
                                    writeContext(context));
                }
                case WorkflowCodes.NODE_XOR -> {
                    String next = graph.chooseXor(node.id(), context);
                    definitions.appendStep(
                            "step_" + UUID.randomUUID(),
                            cursor.instanceId(),
                            owner,
                            node.id(),
                            node.type(),
                            WorkflowCodes.STEP_OK,
                            "{\"next\":\"" + next + "\"}");
                    nodeId = next;
                    cursor =
                            definitions.advanceNode(
                                    cursor.instanceId(),
                                    owner,
                                    cursor.revision(),
                                    nodeId,
                                    writeContext(context));
                }
                case WorkflowCodes.NODE_HUMAN -> {
                    Optional<WorkflowDefinitionAccess.Task> open =
                            definitions.findOpenTask(cursor.instanceId(), node.id(), owner);
                    if (open.isPresent()) {
                        definitions.appendStep(
                                "step_" + UUID.randomUUID(),
                                cursor.instanceId(),
                                owner,
                                node.id(),
                                node.type(),
                                WorkflowCodes.STEP_WAITING,
                                "{\"taskId\":\"" + open.get().taskId() + "\"}");
                        return definitions.markWaiting(
                                cursor.instanceId(),
                                owner,
                                cursor.revision(),
                                node.id(),
                                writeContext(context));
                    }
                    Optional<WorkflowDefinitionAccess.Task> completed =
                            definitions.listTasks(cursor.instanceId(), owner, 50).stream()
                                    .filter(
                                            task ->
                                                    node.id().equals(task.nodeId())
                                                            && WorkflowCodes.TASK_COMPLETED.equals(
                                                                    task.status()))
                                    .findFirst();
                    if (completed.isEmpty()) {
                        WorkflowDefinitionAccess.Task task =
                                definitions.appendTask(
                                        "task_" + UUID.randomUUID(),
                                        cursor.instanceId(),
                                        owner,
                                        node.id(),
                                        node.assigneeRef());
                        definitions.appendStep(
                                "step_" + UUID.randomUUID(),
                                cursor.instanceId(),
                                owner,
                                node.id(),
                                node.type(),
                                WorkflowCodes.STEP_WAITING,
                                "{\"taskId\":\"" + task.taskId() + "\"}");
                        return definitions.markWaiting(
                                cursor.instanceId(),
                                owner,
                                cursor.revision(),
                                node.id(),
                                writeContext(context));
                    }
                    if (completed.get().outputJson() != null
                            && !completed.get().outputJson().isBlank())
                        context = merge(context, completed.get().outputJson());
                    definitions.appendStep(
                            "step_" + UUID.randomUUID(),
                            cursor.instanceId(),
                            owner,
                            node.id(),
                            node.type(),
                            WorkflowCodes.STEP_OK,
                            "{\"taskId\":\"" + completed.get().taskId() + "\"}");
                    nodeId = graph.soleOutgoing(node.id());
                    cursor =
                            definitions.advanceNode(
                                    cursor.instanceId(),
                                    owner,
                                    cursor.revision(),
                                    nodeId,
                                    writeContext(context));
                }
                case WorkflowCodes.NODE_END -> {
                    definitions.appendStep(
                            "step_" + UUID.randomUUID(),
                            cursor.instanceId(),
                            owner,
                            node.id(),
                            node.type(),
                            WorkflowCodes.STEP_OK,
                            "{\"visit\":\"end\"}");
                    return definitions.markCompleted(
                            cursor.instanceId(), owner, cursor.revision(), writeContext(context));
                }
                default -> throw new IllegalStateException("Unsupported node type: " + node.type());
            }
        }
        throw new IllegalStateException("Workflow node visit budget exceeded");
    }

    public WorkflowDefinitionAccess.Instance completeHumanTask(
            String taskId, String ownerAppCode, String outputJson) {
        WorkflowDefinitionAccess.Task task =
                definitions.completeTask(taskId, ownerAppCode, outputJson);
        WorkflowDefinitionAccess.Instance waiting =
                definitions
                        .findInstance(task.instanceId(), ownerAppCode)
                        .orElseThrow(() -> new IllegalStateException("instance missing"));
        if (!WorkflowCodes.INSTANCE_WAITING.equals(waiting.status()))
            throw new IllegalStateException("instance is not WAITING");
        JsonNode context = merge(readContext(waiting), outputJson == null ? "{}" : outputJson);
        WorkflowDefinitionAccess.Instance resumed =
                definitions.resumeRunning(
                        waiting.instanceId(),
                        waiting.ownerAppCode(),
                        waiting.revision(),
                        waiting.currentNodeId(),
                        writeContext(context));
        return runUntilWaitOrEnd(resumed);
    }

    private String sendMessage(WorkflowGraph.Node node, String instanceId, JsonNode context) {
        if (node.actionId() == null || node.actionId().isBlank())
            throw new IllegalStateException("MESSAGE node requires actionId=channelId");
        if (node.assigneeRef() == null || node.assigneeRef().isBlank())
            throw new IllegalStateException("MESSAGE node requires assigneeRef=recipientRef");
        if (!exclusiveHostStores.isRegisteredForOwner(MESSAGING_PLUGIN_ID))
            throw new IllegalStateException(
                    "Messaging plugin inactive; cannot send MESSAGE node " + node.id());
        MessagingChannelAccess channels =
                services.resolve(
                                MessagingChannelAccess.SERVICE_ID,
                                MessagingChannelAccess.CONTRACT_VERSION,
                                MessagingChannelAccess.class)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Messaging channel SPI unavailable"));
        // ADR-0166: MESSAGE resolves channel by id-only when unique ACTIVE across Apps.
        MessagingChannelAccess.Channel channel =
                channels.findActive(node.actionId())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "channelId not found, inactive, or ambiguous across Apps: "
                                                        + node.actionId()));
        String messageId = "msg_" + UUID.randomUUID();
        channels.appendAccepted(
                messageId,
                channel.channelId(),
                channel.ownerAppCode(),
                node.assigneeRef(),
                "workflow:" + instanceId,
                writeContext(context));
        return messageId;
    }

    private JsonNode readContext(WorkflowDefinitionAccess.Instance instance) {
        String raw =
                instance.contextJson() == null || instance.contextJson().isBlank()
                        ? (instance.inputJson() == null || instance.inputJson().isBlank()
                                ? "{}"
                                : instance.inputJson())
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
            JsonNode overlay =
                    mapper.readTree(
                            overlayJson == null || overlayJson.isBlank() ? "{}" : overlayJson);
            if (!base.isObject()) return overlay;
            ObjectNode copy = ((ObjectNode) base).deepCopy();
            if (overlay.isObject())
                overlay.fields()
                        .forEachRemaining(entry -> copy.set(entry.getKey(), entry.getValue()));
            return copy;
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid task outputJson", exception);
        }
    }
}
