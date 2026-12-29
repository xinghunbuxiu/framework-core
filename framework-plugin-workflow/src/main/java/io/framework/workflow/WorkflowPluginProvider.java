package io.framework.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.node.NodeHandler;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 工作流：定义图 + 启动受理 + 人工任务续跑（ADR-0047/0053/0079/0133/0167）。 */
public final class WorkflowPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.workflow.internal.WorkflowPluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.workflow";

    public static final String DEFINITION_CONTRIBUTION_KEY = "definition";
    public static final String DEFINITION_NODE_TYPE = "APP.io.framework.workflow/DEFINITION";
    public static final String ACTION_DEFINITION_LIST = "workflow.definition.list";
    public static final String ACTION_DEFINITION_GET = "workflow.definition.get";
    public static final String ACTION_DEFINITION_CREATE = "workflow.definition.create";
    public static final String ACTION_DEFINITION_UPDATE = "workflow.definition.update";
    public static final String ACTION_DEFINITION_DISABLE = "workflow.definition.disable";
    public static final String ACTION_INSTANCE_START = "workflow.instance.start";
    public static final String ACTION_INSTANCE_GET = "workflow.instance.get";
    public static final String ACTION_INSTANCE_STEPS = "workflow.instance.steps";
    public static final String ACTION_INSTANCE_TASKS = "workflow.instance.tasks";
    public static final String ACTION_TASK_COMPLETE = "workflow.task.complete";
    public static final String ACTION_TASK_REJECT = "workflow.task.reject";
    public static final String ACTION_INSTANCE_CANCEL = "workflow.instance.cancel";

    public static final String SERVICE_DEFINITION = "framework.workflow.definition";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        Map<String, NodeHandler> handlers = new LinkedHashMap<>();
        handlers.put(ACTION_DEFINITION_LIST, this::listDefinitions);
        handlers.put(ACTION_DEFINITION_GET, this::getDefinition);
        handlers.put(ACTION_DEFINITION_CREATE, this::createDefinition);
        handlers.put(ACTION_DEFINITION_UPDATE, this::updateDefinition);
        handlers.put(ACTION_DEFINITION_DISABLE, this::disableDefinition);
        handlers.put(ACTION_INSTANCE_START, this::startInstance);
        handlers.put(ACTION_INSTANCE_GET, this::getInstance);
        handlers.put(ACTION_INSTANCE_STEPS, this::listSteps);
        handlers.put(ACTION_INSTANCE_TASKS, this::listTasks);
        handlers.put(ACTION_TASK_COMPLETE, this::completeTask);
        handlers.put(ACTION_TASK_REJECT, this::rejectTask);
        handlers.put(ACTION_INSTANCE_CANCEL, this::cancelInstance);
        return List.of(new NodeContribution(DEFINITION_CONTRIBUTION_KEY, Map.copyOf(handlers)));
    }

    private JsonNode listDefinitions(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        List<DefinitionView> items =
                definitions().listActive(owner).stream().map(DefinitionView::from).toList();
        return mapper.valueToTree(new DefinitionListResponse(items));
    }

    private JsonNode getDefinition(JsonNode input, AuthenticatedContext context) {
        DefinitionGetRequest request = read(input, DefinitionGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return definitions()
                .find(request.definitionId(), owner)
                .<JsonNode>map(
                        definition -> mapper.valueToTree(DefinitionGetResponse.found(definition)))
                .orElseGet(() -> mapper.valueToTree(DefinitionGetResponse.missing()));
    }

    private JsonNode createDefinition(JsonNode input, AuthenticatedContext context) {
        DefinitionCreateRequest request = read(input, DefinitionCreateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        String graphJson =
                request.graph() == null || request.graph().isNull()
                        ? null
                        : request.graph().toString();
        return mapper.valueToTree(
                DefinitionView.from(
                        definitions()
                                .create(
                                        request.definitionId(),
                                        request.displayName(),
                                        graphJson,
                                        owner)));
    }

    private JsonNode updateDefinition(JsonNode input, AuthenticatedContext context) {
        DefinitionUpdateRequest request = read(input, DefinitionUpdateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        String graphJson =
                request.graph() == null || request.graph().isNull()
                        ? null
                        : request.graph().toString();
        return mapper.valueToTree(
                DefinitionView.from(
                        definitions()
                                .update(
                                        request.definitionId(),
                                        request.displayName(),
                                        graphJson,
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode disableDefinition(JsonNode input, AuthenticatedContext context) {
        DefinitionDisableRequest request = read(input, DefinitionDisableRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                DefinitionView.from(
                        definitions()
                                .disable(
                                        request.definitionId(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode startInstance(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        InstanceStartRequest request = read(input, InstanceStartRequest.class);
        if (definitions().findActive(request.definitionId(), owner).isEmpty())
            throw new IllegalArgumentException("definitionId not found or inactive");
        String instanceId =
                request.instanceId() == null || request.instanceId().isBlank()
                        ? "wf_" + UUID.randomUUID()
                        : request.instanceId();
        String inputJson =
                request.input() == null || request.input().isNull()
                        ? "{}"
                        : request.input().toString();
        WorkflowDefinitionAccess.Instance stored =
                definitions()
                        .appendAccepted(
                                instanceId,
                                request.definitionId(),
                                owner,
                                request.businessKey(),
                                inputJson);
        return mapper.valueToTree(
                new InstanceStartResponse(
                        true, stored.instanceId(), stored.definitionId(), stored.status()));
    }

    private JsonNode getInstance(JsonNode input, AuthenticatedContext context) {
        InstanceGetRequest request = read(input, InstanceGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return definitions()
                .findInstance(request.instanceId(), owner)
                .<JsonNode>map(instance -> mapper.valueToTree(InstanceGetResponse.found(instance)))
                .orElseGet(() -> mapper.valueToTree(InstanceGetResponse.missing()));
    }

    private JsonNode listSteps(JsonNode input, AuthenticatedContext context) {
        InstanceStepsRequest request = read(input, InstanceStepsRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        int limit = request.limit() == null ? 50 : request.limit();
        List<StepView> items =
                definitions().listSteps(request.instanceId(), owner, limit).stream()
                        .map(StepView::from)
                        .toList();
        return mapper.valueToTree(new StepListResponse(items));
    }

    private JsonNode listTasks(JsonNode input, AuthenticatedContext context) {
        InstanceTasksRequest request = read(input, InstanceTasksRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        int limit = request.limit() == null ? 50 : request.limit();
        List<TaskView> items =
                definitions().listTasks(request.instanceId(), owner, limit).stream()
                        .map(TaskView::from)
                        .toList();
        return mapper.valueToTree(new TaskListResponse(items));
    }

    private JsonNode completeTask(JsonNode input, AuthenticatedContext context) {
        TaskCompleteRequest request = read(input, TaskCompleteRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        String outputJson =
                request.output() == null || request.output().isNull()
                        ? "{}"
                        : request.output().toString();
        WorkflowDefinitionAccess.Instance instance =
                definitions().completeTaskAndContinue(request.taskId(), owner, outputJson);
        return mapper.valueToTree(InstanceGetResponse.found(instance));
    }

    private JsonNode rejectTask(JsonNode input, AuthenticatedContext context) {
        TaskRejectRequest request = read(input, TaskRejectRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        String reasonJson =
                request.reason() == null || request.reason().isNull()
                        ? "{}"
                        : request.reason().toString();
        WorkflowDefinitionAccess.Instance instance =
                definitions().rejectTaskAndFail(request.taskId(), owner, reasonJson);
        return mapper.valueToTree(InstanceGetResponse.found(instance));
    }

    private JsonNode cancelInstance(JsonNode input, AuthenticatedContext context) {
        InstanceCancelRequest request = read(input, InstanceCancelRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        String reasonJson =
                request.reason() == null || request.reason().isNull()
                        ? "{}"
                        : request.reason().toString();
        WorkflowDefinitionAccess.Instance instance =
                definitions()
                        .cancelInstance(
                                request.instanceId(),
                                owner,
                                request.expectedRevision(),
                                reasonJson);
        return mapper.valueToTree(InstanceGetResponse.found(instance));
    }

    private WorkflowDefinitionAccess definitions() {
        return pluginContext.service(SERVICE_DEFINITION, WorkflowDefinitionAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record DefinitionView(
            String definitionId,
            String displayName,
            String status,
            String graphJson,
            int graphVersion,
            long revision) {
        static DefinitionView from(WorkflowDefinitionAccess.Definition definition) {
            return new DefinitionView(
                    definition.definitionId(),
                    definition.displayName(),
                    definition.status(),
                    definition.graphJson(),
                    definition.graphVersion(),
                    definition.revision());
        }
    }

    private record StepView(
            String stepId,
            String instanceId,
            String nodeId,
            String nodeType,
            String status,
            String detailJson,
            String createdAt) {
        static StepView from(WorkflowDefinitionAccess.Step step) {
            return new StepView(
                    step.stepId(),
                    step.instanceId(),
                    step.nodeId(),
                    step.nodeType(),
                    step.status(),
                    step.detailJson(),
                    step.createdAt() == null ? null : step.createdAt().toString());
        }
    }

    private record TaskView(
            String taskId,
            String instanceId,
            String nodeId,
            String status,
            String assigneeRef,
            String outputJson,
            String createdAt,
            String completedAt) {
        static TaskView from(WorkflowDefinitionAccess.Task task) {
            return new TaskView(
                    task.taskId(),
                    task.instanceId(),
                    task.nodeId(),
                    task.status(),
                    task.assigneeRef(),
                    task.outputJson(),
                    task.createdAt() == null ? null : task.createdAt().toString(),
                    task.completedAt() == null ? null : task.completedAt().toString());
        }
    }

    private record DefinitionListResponse(List<DefinitionView> items) {}

    private record StepListResponse(List<StepView> items) {}

    private record TaskListResponse(List<TaskView> items) {}

    private record DefinitionGetRequest(String definitionId) {}

    private record DefinitionGetResponse(
            boolean found,
            String definitionId,
            String displayName,
            String status,
            String graphJson,
            Integer graphVersion,
            Long revision) {
        static DefinitionGetResponse found(WorkflowDefinitionAccess.Definition definition) {
            return new DefinitionGetResponse(
                    true,
                    definition.definitionId(),
                    definition.displayName(),
                    definition.status(),
                    definition.graphJson(),
                    definition.graphVersion(),
                    definition.revision());
        }

        static DefinitionGetResponse missing() {
            return new DefinitionGetResponse(false, null, null, null, null, null, null);
        }
    }

    private record DefinitionCreateRequest(
            String definitionId, String displayName, JsonNode graph) {}

    private record DefinitionUpdateRequest(
            String definitionId, String displayName, JsonNode graph, long expectedRevision) {}

    private record DefinitionDisableRequest(String definitionId, long expectedRevision) {}

    private record InstanceStartRequest(
            String instanceId, String definitionId, String businessKey, JsonNode input) {}

    private record InstanceStartResponse(
            boolean accepted, String instanceId, String definitionId, String status) {}

    private record InstanceGetRequest(String instanceId) {}

    private record InstanceStepsRequest(String instanceId, Integer limit) {}

    private record InstanceTasksRequest(String instanceId, Integer limit) {}

    private record TaskCompleteRequest(String taskId, JsonNode output) {}

    private record TaskRejectRequest(String taskId, JsonNode reason) {}

    private record InstanceCancelRequest(
            String instanceId, long expectedRevision, JsonNode reason) {}

    private record InstanceGetResponse(
            boolean found,
            String instanceId,
            String definitionId,
            String businessKey,
            String inputJson,
            String status,
            String currentNodeId,
            String contextJson,
            Integer graphVersion,
            Long revision) {
        static InstanceGetResponse found(WorkflowDefinitionAccess.Instance instance) {
            return new InstanceGetResponse(
                    true,
                    instance.instanceId(),
                    instance.definitionId(),
                    instance.businessKey(),
                    instance.inputJson(),
                    instance.status(),
                    instance.currentNodeId(),
                    instance.contextJson(),
                    instance.graphVersion(),
                    instance.revision());
        }

        static InstanceGetResponse missing() {
            return new InstanceGetResponse(
                    false, null, null, null, null, null, null, null, null, null);
        }
    }
}
