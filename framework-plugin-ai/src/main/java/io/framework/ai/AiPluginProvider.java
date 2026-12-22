package io.framework.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.ai.AiModelAccess;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * AI：模型目录 + 调用受理（ADR-0050/0056/0082/0136）。
 */
public final class AiPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.ai";

    public static final String MODEL_CONTRIBUTION_KEY = "model";
    public static final String MODEL_NODE_TYPE = "APP.io.framework.ai/MODEL";
    public static final String ACTION_MODEL_LIST = "ai.model.list";
    public static final String ACTION_MODEL_GET = "ai.model.get";
    public static final String ACTION_MODEL_CREATE = "ai.model.create";
    public static final String ACTION_MODEL_UPDATE = "ai.model.update";
    public static final String ACTION_MODEL_DISABLE = "ai.model.disable";
    public static final String ACTION_INVOCATION_ACCEPT = "ai.invocation.accept";
    public static final String ACTION_INVOCATION_GET = "ai.invocation.get";

    public static final String SERVICE_MODEL = "framework.ai.model";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(new NodeContribution(MODEL_CONTRIBUTION_KEY, Map.of(
            ACTION_MODEL_LIST, this::listModels,
            ACTION_MODEL_GET, this::getModel,
            ACTION_MODEL_CREATE, this::createModel,
            ACTION_MODEL_UPDATE, this::updateModel,
            ACTION_MODEL_DISABLE, this::disableModel,
            ACTION_INVOCATION_ACCEPT, this::acceptInvocation,
            ACTION_INVOCATION_GET, this::getInvocation)));
    }

    private JsonNode listModels(JsonNode input, AuthenticatedContext context) {
        List<ModelView> items = models().listActive().stream().map(ModelView::from).toList();
        return mapper.valueToTree(new ModelListResponse(items));
    }

    private JsonNode getModel(JsonNode input, AuthenticatedContext context) {
        ModelGetRequest request = read(input, ModelGetRequest.class);
        return models().find(request.modelId())
            .<JsonNode>map(model -> mapper.valueToTree(ModelGetResponse.found(model)))
            .orElseGet(() -> mapper.valueToTree(ModelGetResponse.missing()));
    }

    private JsonNode createModel(JsonNode input, AuthenticatedContext context) {
        ModelCreateRequest request = read(input, ModelCreateRequest.class);
        return mapper.valueToTree(ModelView.from(models().create(
            request.modelId(), request.displayName(), request.providerRef())));
    }

    private JsonNode updateModel(JsonNode input, AuthenticatedContext context) {
        ModelUpdateRequest request = read(input, ModelUpdateRequest.class);
        return mapper.valueToTree(ModelView.from(models().update(
            request.modelId(), request.displayName(), request.providerRef(),
            request.expectedRevision())));
    }

    private JsonNode disableModel(JsonNode input, AuthenticatedContext context) {
        ModelDisableRequest request = read(input, ModelDisableRequest.class);
        return mapper.valueToTree(ModelView.from(models().disable(
            request.modelId(), request.expectedRevision())));
    }

    private JsonNode acceptInvocation(JsonNode input, AuthenticatedContext context) {
        InvocationAcceptRequest request = read(input, InvocationAcceptRequest.class);
        if (models().findActive(request.modelId()).isEmpty())
            throw new IllegalArgumentException("modelId not found or inactive");
        String invocationId = request.invocationId() == null || request.invocationId().isBlank()
            ? "inv_" + UUID.randomUUID()
            : request.invocationId();
        String inputJson = request.input() == null || request.input().isNull()
            ? "{}"
            : request.input().toString();
        AiModelAccess.Invocation stored = models().appendAccepted(
            invocationId, request.modelId(), inputJson);
        return mapper.valueToTree(new InvocationAcceptResponse(
            true, stored.invocationId(), stored.modelId(), stored.status()));
    }

    private JsonNode getInvocation(JsonNode input, AuthenticatedContext context) {
        InvocationGetRequest request = read(input, InvocationGetRequest.class);
        return models().findInvocation(request.invocationId())
            .<JsonNode>map(invocation -> mapper.valueToTree(InvocationGetResponse.found(invocation)))
            .orElseGet(() -> mapper.valueToTree(InvocationGetResponse.missing()));
    }

    private AiModelAccess models() {
        return pluginContext.service(SERVICE_MODEL, AiModelAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record ModelView(
        String modelId,
        String displayName,
        String providerRef,
        String status,
        long revision
    ) {
        static ModelView from(AiModelAccess.Model model) {
            return new ModelView(
                model.modelId(),
                model.displayName(),
                model.providerRef(),
                model.status(),
                model.revision());
        }
    }

    private record ModelListResponse(List<ModelView> items) {}
    private record ModelGetRequest(String modelId) {}
    private record ModelGetResponse(
        boolean found,
        String modelId,
        String displayName,
        String providerRef,
        String status,
        Long revision
    ) {
        static ModelGetResponse found(AiModelAccess.Model model) {
            return new ModelGetResponse(true, model.modelId(), model.displayName(),
                model.providerRef(), model.status(), model.revision());
        }

        static ModelGetResponse missing() {
            return new ModelGetResponse(false, null, null, null, null, null);
        }
    }

    private record ModelCreateRequest(String modelId, String displayName, String providerRef) {}
    private record ModelUpdateRequest(
        String modelId, String displayName, String providerRef, long expectedRevision
    ) {}
    private record ModelDisableRequest(String modelId, long expectedRevision) {}

    private record InvocationAcceptRequest(String invocationId, String modelId, JsonNode input) {}
    private record InvocationAcceptResponse(
        boolean accepted, String invocationId, String modelId, String status
    ) {}
    private record InvocationGetRequest(String invocationId) {}
    private record InvocationGetResponse(
        boolean found,
        String invocationId,
        String modelId,
        String inputJson,
        String status,
        String outputJson,
        String lastError,
        Long revision
    ) {
        static InvocationGetResponse found(AiModelAccess.Invocation invocation) {
            return new InvocationGetResponse(true, invocation.invocationId(), invocation.modelId(),
                invocation.inputJson(), invocation.status(), invocation.outputJson(),
                invocation.lastError(), invocation.revision());
        }

        static InvocationGetResponse missing() {
            return new InvocationGetResponse(false, null, null, null, null, null, null, null);
        }
    }
}
