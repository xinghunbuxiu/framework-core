package io.framework.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.ai.AiModelAccess;
import io.framework.api.app.AppScope;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** AI：模型目录 + 调用受理/取消（ADR-0050/0056/0082/0136/0155/0167）。 */
public final class AiPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(io.framework.ai.internal.AiPluginRuntimeConfiguration.class);
    }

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
    public static final String ACTION_INVOCATION_CANCEL = "ai.invocation.cancel";

    public static final String SERVICE_MODEL = "framework.ai.model";
    private static final String STATUS_ACCEPTED = "ACCEPTED";
    private static final int MAX_PROMPT_CHARS = 4_000;

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(
                new NodeContribution(
                        MODEL_CONTRIBUTION_KEY,
                        Map.of(
                                ACTION_MODEL_LIST, this::listModels,
                                ACTION_MODEL_GET, this::getModel,
                                ACTION_MODEL_CREATE, this::createModel,
                                ACTION_MODEL_UPDATE, this::updateModel,
                                ACTION_MODEL_DISABLE, this::disableModel,
                                ACTION_INVOCATION_ACCEPT, this::acceptInvocation,
                                ACTION_INVOCATION_GET, this::getInvocation,
                                ACTION_INVOCATION_CANCEL, this::cancelInvocation)));
    }

    private JsonNode listModels(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        List<ModelView> items = models().listActive(owner).stream().map(ModelView::from).toList();
        return mapper.valueToTree(new ModelListResponse(items));
    }

    private JsonNode getModel(JsonNode input, AuthenticatedContext context) {
        ModelGetRequest request = read(input, ModelGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return models().find(request.modelId(), owner)
                .<JsonNode>map(model -> mapper.valueToTree(ModelGetResponse.found(model)))
                .orElseGet(() -> mapper.valueToTree(ModelGetResponse.missing()));
    }

    private JsonNode createModel(JsonNode input, AuthenticatedContext context) {
        ModelCreateRequest request = read(input, ModelCreateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                ModelView.from(
                        models().create(
                                        request.modelId(),
                                        request.displayName(),
                                        request.providerRef(),
                                        owner)));
    }

    private JsonNode updateModel(JsonNode input, AuthenticatedContext context) {
        ModelUpdateRequest request = read(input, ModelUpdateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                ModelView.from(
                        models().update(
                                        request.modelId(),
                                        request.displayName(),
                                        request.providerRef(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode disableModel(JsonNode input, AuthenticatedContext context) {
        ModelDisableRequest request = read(input, ModelDisableRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                ModelView.from(
                        models().disable(request.modelId(), request.expectedRevision(), owner)));
    }

    private JsonNode acceptInvocation(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        InvocationAcceptRequest request = read(input, InvocationAcceptRequest.class);
        if (models().findActive(request.modelId(), owner).isEmpty())
            throw new IllegalArgumentException("modelId not found or inactive");
        String invocationId =
                request.invocationId() == null || request.invocationId().isBlank()
                        ? "inv_" + UUID.randomUUID()
                        : request.invocationId();
        JsonNode payload =
                request.input() == null || request.input().isNull()
                        ? mapper.createObjectNode()
                        : request.input();
        if (!payload.isObject()) throw new IllegalArgumentException("input must be a JSON object");
        enforceInputBounds(payload);
        String inputJson = payload.toString();
        AiModelAccess.Invocation stored =
                models().appendAccepted(invocationId, request.modelId(), owner, inputJson);
        return mapper.valueToTree(
                new InvocationAcceptResponse(
                        true, stored.invocationId(), stored.modelId(), stored.status()));
    }

    private JsonNode getInvocation(JsonNode input, AuthenticatedContext context) {
        InvocationGetRequest request = read(input, InvocationGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return models().findInvocation(request.invocationId(), owner)
                .<JsonNode>map(
                        invocation -> mapper.valueToTree(InvocationGetResponse.found(invocation)))
                .orElseGet(() -> mapper.valueToTree(InvocationGetResponse.missing()));
    }

    private JsonNode cancelInvocation(JsonNode input, AuthenticatedContext context) {
        InvocationCancelRequest request = read(input, InvocationCancelRequest.class);
        if (request.invocationId() == null || request.invocationId().isBlank())
            throw new IllegalArgumentException("invocationId is required");
        if (request.expectedRevision() == null || request.expectedRevision() < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String owner = AppScope.requireOwnerAppCode();
        AiModelAccess.Invocation current =
                models().findInvocation(request.invocationId(), owner)
                        .orElseThrow(() -> new IllegalArgumentException("invocation not found"));
        if (!STATUS_ACCEPTED.equals(current.status()))
            throw new IllegalArgumentException("invocation is not ACCEPTED");
        AiModelAccess.Invocation failed =
                models().markFailed(
                                request.invocationId(),
                                owner,
                                request.expectedRevision(),
                                "CANCELLED");
        return mapper.valueToTree(
                new InvocationCancelResponse(
                        true,
                        failed.invocationId(),
                        failed.status(),
                        failed.lastError(),
                        failed.revision()));
    }

    private static void enforceInputBounds(JsonNode payload) {
        payload.fields()
                .forEachRemaining(
                        entry -> {
                            JsonNode value = entry.getValue();
                            if (value != null
                                    && value.isTextual()
                                    && value.asText().length() > MAX_PROMPT_CHARS)
                                throw new IllegalArgumentException(
                                        "input."
                                                + entry.getKey()
                                                + " exceeds "
                                                + MAX_PROMPT_CHARS
                                                + " characters");
                        });
    }

    private AiModelAccess models() {
        return pluginContext.service(SERVICE_MODEL, AiModelAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record ModelView(
            String modelId, String displayName, String providerRef, String status, long revision) {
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
            Long revision) {
        static ModelGetResponse found(AiModelAccess.Model model) {
            return new ModelGetResponse(
                    true,
                    model.modelId(),
                    model.displayName(),
                    model.providerRef(),
                    model.status(),
                    model.revision());
        }

        static ModelGetResponse missing() {
            return new ModelGetResponse(false, null, null, null, null, null);
        }
    }

    private record ModelCreateRequest(String modelId, String displayName, String providerRef) {}

    private record ModelUpdateRequest(
            String modelId, String displayName, String providerRef, long expectedRevision) {}

    private record ModelDisableRequest(String modelId, long expectedRevision) {}

    private record InvocationAcceptRequest(String invocationId, String modelId, JsonNode input) {}

    private record InvocationAcceptResponse(
            boolean accepted, String invocationId, String modelId, String status) {}

    private record InvocationGetRequest(String invocationId) {}

    private record InvocationGetResponse(
            boolean found,
            String invocationId,
            String modelId,
            String inputJson,
            String status,
            String outputJson,
            String lastError,
            Long revision) {
        static InvocationGetResponse found(AiModelAccess.Invocation invocation) {
            return new InvocationGetResponse(
                    true,
                    invocation.invocationId(),
                    invocation.modelId(),
                    invocation.inputJson(),
                    invocation.status(),
                    invocation.outputJson(),
                    invocation.lastError(),
                    invocation.revision());
        }

        static InvocationGetResponse missing() {
            return new InvocationGetResponse(false, null, null, null, null, null, null, null);
        }
    }

    private record InvocationCancelRequest(String invocationId, Long expectedRevision) {}

    private record InvocationCancelResponse(
            boolean cancelled,
            String invocationId,
            String status,
            String lastError,
            long revision) {}
}
