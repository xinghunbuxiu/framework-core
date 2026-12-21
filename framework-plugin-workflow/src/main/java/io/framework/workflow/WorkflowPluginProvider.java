package io.framework.workflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.workflow.WorkflowDefinitionAccess;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 工作流：定义目录 + 启动受理（ADR-0047/0053/0079）。
 */
public final class WorkflowPluginProvider implements FrameworkPluginProvider {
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
        return List.of(new NodeContribution(DEFINITION_CONTRIBUTION_KEY, Map.of(
            ACTION_DEFINITION_LIST, this::listDefinitions,
            ACTION_DEFINITION_GET, this::getDefinition,
            ACTION_DEFINITION_CREATE, this::createDefinition,
            ACTION_DEFINITION_UPDATE, this::updateDefinition,
            ACTION_DEFINITION_DISABLE, this::disableDefinition,
            ACTION_INSTANCE_START, this::startInstance,
            ACTION_INSTANCE_GET, this::getInstance)));
    }

    private JsonNode listDefinitions(JsonNode input, AuthenticatedContext context) {
        List<DefinitionView> items = definitions().listActive().stream().map(DefinitionView::from).toList();
        return mapper.valueToTree(new DefinitionListResponse(items));
    }

    private JsonNode getDefinition(JsonNode input, AuthenticatedContext context) {
        DefinitionGetRequest request = read(input, DefinitionGetRequest.class);
        return definitions().find(request.definitionId())
            .<JsonNode>map(definition -> mapper.valueToTree(DefinitionGetResponse.found(definition)))
            .orElseGet(() -> mapper.valueToTree(DefinitionGetResponse.missing()));
    }

    private JsonNode createDefinition(JsonNode input, AuthenticatedContext context) {
        DefinitionCreateRequest request = read(input, DefinitionCreateRequest.class);
        return mapper.valueToTree(DefinitionView.from(definitions().create(
            request.definitionId(), request.displayName())));
    }

    private JsonNode updateDefinition(JsonNode input, AuthenticatedContext context) {
        DefinitionUpdateRequest request = read(input, DefinitionUpdateRequest.class);
        return mapper.valueToTree(DefinitionView.from(definitions().update(
            request.definitionId(), request.displayName(), request.expectedRevision())));
    }

    private JsonNode disableDefinition(JsonNode input, AuthenticatedContext context) {
        DefinitionDisableRequest request = read(input, DefinitionDisableRequest.class);
        return mapper.valueToTree(DefinitionView.from(definitions().disable(
            request.definitionId(), request.expectedRevision())));
    }

    private JsonNode startInstance(JsonNode input, AuthenticatedContext context) {
        InstanceStartRequest request = read(input, InstanceStartRequest.class);
        if (definitions().findActive(request.definitionId()).isEmpty())
            throw new IllegalArgumentException("definitionId not found or inactive");
        String instanceId = request.instanceId() == null || request.instanceId().isBlank()
            ? "wf_" + UUID.randomUUID()
            : request.instanceId();
        String inputJson = request.input() == null || request.input().isNull()
            ? "{}"
            : request.input().toString();
        WorkflowDefinitionAccess.Instance stored = definitions().appendAccepted(
            instanceId,
            request.definitionId(),
            request.businessKey(),
            inputJson);
        return mapper.valueToTree(new InstanceStartResponse(
            true, stored.instanceId(), stored.definitionId(), stored.status()));
    }

    private JsonNode getInstance(JsonNode input, AuthenticatedContext context) {
        InstanceGetRequest request = read(input, InstanceGetRequest.class);
        return definitions().findInstance(request.instanceId())
            .<JsonNode>map(instance -> mapper.valueToTree(InstanceGetResponse.found(instance)))
            .orElseGet(() -> mapper.valueToTree(InstanceGetResponse.missing()));
    }

    private WorkflowDefinitionAccess definitions() {
        return pluginContext.service(SERVICE_DEFINITION, WorkflowDefinitionAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record DefinitionView(
        String definitionId,
        String displayName,
        String status,
        long revision
    ) {
        static DefinitionView from(WorkflowDefinitionAccess.Definition definition) {
            return new DefinitionView(
                definition.definitionId(),
                definition.displayName(),
                definition.status(),
                definition.revision());
        }
    }

    private record DefinitionListResponse(List<DefinitionView> items) {}
    private record DefinitionGetRequest(String definitionId) {}
    private record DefinitionGetResponse(
        boolean found,
        String definitionId,
        String displayName,
        String status,
        Long revision
    ) {
        static DefinitionGetResponse found(WorkflowDefinitionAccess.Definition definition) {
            return new DefinitionGetResponse(true, definition.definitionId(), definition.displayName(),
                definition.status(), definition.revision());
        }

        static DefinitionGetResponse missing() {
            return new DefinitionGetResponse(false, null, null, null, null);
        }
    }

    private record DefinitionCreateRequest(String definitionId, String displayName) {}
    private record DefinitionUpdateRequest(String definitionId, String displayName, long expectedRevision) {}
    private record DefinitionDisableRequest(String definitionId, long expectedRevision) {}

    private record InstanceStartRequest(
        String instanceId,
        String definitionId,
        String businessKey,
        JsonNode input
    ) {}
    private record InstanceStartResponse(
        boolean accepted, String instanceId, String definitionId, String status
    ) {}
    private record InstanceGetRequest(String instanceId) {}
    private record InstanceGetResponse(
        boolean found,
        String instanceId,
        String definitionId,
        String businessKey,
        String inputJson,
        String status,
        Long revision
    ) {
        static InstanceGetResponse found(WorkflowDefinitionAccess.Instance instance) {
            return new InstanceGetResponse(true, instance.instanceId(), instance.definitionId(),
                instance.businessKey(), instance.inputJson(), instance.status(), instance.revision());
        }

        static InstanceGetResponse missing() {
            return new InstanceGetResponse(false, null, null, null, null, null, null);
        }
    }
}
