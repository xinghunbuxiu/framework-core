package io.framework.device;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.device.DeviceAccess;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 设备中心：登记 + USES + resolve + 心跳 + 指令受理 + 关系物化（ADR-0101…0105）。 */
public final class DevicePluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.device.internal.DevicePluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.device";

    public static final String DEVICE_CONTRIBUTION_KEY = "device";
    public static final String DEVICE_NODE_TYPE = "APP.io.framework.device/DEVICE";

    public static final String ACTION_LIST = "device.list";
    public static final String ACTION_GET = "device.get";
    public static final String ACTION_CREATE = "device.create";
    public static final String ACTION_UPDATE = "device.update";
    public static final String ACTION_DISABLE = "device.disable";
    public static final String ACTION_BIND_NODE = "device.bind-node";
    public static final String ACTION_CLEAR_NODE = "device.clear-node";
    public static final String ACTION_BIND_SCOPE = "device.bind-scope";
    public static final String ACTION_UNBIND_SCOPE = "device.unbind-scope";
    public static final String ACTION_REIFY_SCOPE = "device.reify-scope";
    public static final String ACTION_MATERIALIZE_RELATION = "device.materialize-relation";
    public static final String ACTION_LIST_BINDINGS = "device.list-bindings";
    public static final String ACTION_RESOLVE = "device.resolve";
    public static final String ACTION_HEARTBEAT = "device.heartbeat";
    public static final String ACTION_COMMAND_ACCEPT = "device.command.accept";
    public static final String ACTION_COMMAND_GET = "device.command.get";
    public static final String ACTION_COMMAND_LIST_ACCEPTED = "device.command.list-accepted";
    public static final String ACTION_COMMAND_COMPLETE = "device.command.complete";
    public static final String ACTION_COMMAND_FAIL = "device.command.fail";

    public static final String SERVICE_DEVICE = "framework.device.registry";
    public static final String SERVICE_SECRET = "framework.secret.material";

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
                        DEVICE_CONTRIBUTION_KEY,
                        Map.ofEntries(
                                Map.entry(ACTION_LIST, this::listDevices),
                                Map.entry(ACTION_GET, this::getDevice),
                                Map.entry(ACTION_CREATE, this::createDevice),
                                Map.entry(ACTION_UPDATE, this::updateDevice),
                                Map.entry(ACTION_DISABLE, this::disableDevice),
                                Map.entry(ACTION_BIND_NODE, this::bindNode),
                                Map.entry(ACTION_CLEAR_NODE, this::clearNode),
                                Map.entry(ACTION_BIND_SCOPE, this::bindScope),
                                Map.entry(ACTION_UNBIND_SCOPE, this::unbindScope),
                                Map.entry(ACTION_REIFY_SCOPE, this::reifyScope),
                                Map.entry(ACTION_MATERIALIZE_RELATION, this::materializeRelation),
                                Map.entry(ACTION_LIST_BINDINGS, this::listBindings),
                                Map.entry(ACTION_RESOLVE, this::resolveDevice),
                                Map.entry(ACTION_HEARTBEAT, this::heartbeat),
                                Map.entry(ACTION_COMMAND_ACCEPT, this::acceptCommand),
                                Map.entry(ACTION_COMMAND_GET, this::getCommand),
                                Map.entry(ACTION_COMMAND_LIST_ACCEPTED, this::listAcceptedCommands),
                                Map.entry(ACTION_COMMAND_COMPLETE, this::completeCommand),
                                Map.entry(ACTION_COMMAND_FAIL, this::failCommand))));
    }

    private JsonNode listDevices(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        DeviceListRequest request = read(input, DeviceListRequest.class);
        List<DeviceView> items =
                devices().listActive(request.deviceKind(), owner).stream()
                        .map(DeviceView::from)
                        .toList();
        return mapper.valueToTree(new DeviceListResponse(items));
    }

    private JsonNode getDevice(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        DeviceGetRequest request = read(input, DeviceGetRequest.class);
        return devices()
                .find(request.deviceId(), owner)
                .<JsonNode>map(device -> mapper.valueToTree(DeviceGetResponse.found(device)))
                .orElseGet(() -> mapper.valueToTree(DeviceGetResponse.missing()));
    }

    private JsonNode createDevice(JsonNode input, AuthenticatedContext context) {
        DeviceCreateRequest request = read(input, DeviceCreateRequest.class);
        String owner = AppScope.resolveOwnerAppCode(request.ownerAppCode());
        String kind = DeviceRules.requireKind(request.deviceKind());
        assertSecretIfPresent(request.credentialSecretRef(), owner);
        return mapper.valueToTree(
                DeviceView.from(
                        devices()
                                .create(
                                        request.deviceId(),
                                        request.displayName(),
                                        kind,
                                        request.externalRef(),
                                        request.credentialSecretRef(),
                                        owner)));
    }

    private JsonNode updateDevice(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        DeviceUpdateRequest request = read(input, DeviceUpdateRequest.class);
        DeviceAccess.Device current =
                devices()
                        .findActive(request.deviceId(), owner)
                        .orElseThrow(
                                () ->
                                        new IllegalArgumentException(
                                                "deviceId not found or inactive"));
        assertSecretIfPresent(request.credentialSecretRef(), current.ownerAppCode());
        return mapper.valueToTree(
                DeviceView.from(
                        devices()
                                .update(
                                        request.deviceId(),
                                        request.displayName(),
                                        request.externalRef(),
                                        request.credentialSecretRef(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode disableDevice(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        DeviceDisableRequest request = read(input, DeviceDisableRequest.class);
        return mapper.valueToTree(
                DeviceView.from(
                        devices().disable(request.deviceId(), request.expectedRevision(), owner)));
    }

    private JsonNode bindNode(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        BindNodeRequest request = read(input, BindNodeRequest.class);
        return mapper.valueToTree(
                DeviceView.from(
                        devices()
                                .bindFrameworkNode(
                                        request.deviceId(),
                                        request.frameworkNodeId(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode clearNode(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        ClearNodeRequest request = read(input, ClearNodeRequest.class);
        return mapper.valueToTree(
                DeviceView.from(
                        devices()
                                .clearFrameworkNode(
                                        request.deviceId(), request.expectedRevision(), owner)));
    }

    private JsonNode bindScope(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        BindScopeRequest request = read(input, BindScopeRequest.class);
        return mapper.valueToTree(
                BindingView.from(
                        devices()
                                .bindScope(
                                        request.scopeRef(),
                                        request.deviceId(),
                                        owner,
                                        request.sourceNodeId())));
    }

    private JsonNode unbindScope(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        UnbindScopeRequest request = read(input, UnbindScopeRequest.class);
        return mapper.valueToTree(
                BindingView.from(
                        devices()
                                .unbindScope(
                                        request.scopeRef(),
                                        request.deviceId(),
                                        owner,
                                        request.expectedRevision())));
    }

    private JsonNode reifyScope(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        ReifyScopeRequest request = read(input, ReifyScopeRequest.class);
        return mapper.valueToTree(
                BindingView.from(
                        devices()
                                .reifyScope(
                                        request.scopeRef(),
                                        request.deviceId(),
                                        owner,
                                        request.sourceNodeId(),
                                        request.expectedRevision())));
    }

    private JsonNode materializeRelation(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        MaterializeRelationRequest request = read(input, MaterializeRelationRequest.class);
        return mapper.valueToTree(
                BindingView.from(
                        devices()
                                .materializeRelation(
                                        request.scopeRef(),
                                        request.deviceId(),
                                        owner,
                                        request.expectedRevision())));
    }

    private JsonNode listBindings(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        ListBindingsRequest request = read(input, ListBindingsRequest.class);
        List<BindingView> items =
                devices().listActiveBindingsByScope(request.scopeRef()).stream()
                        .filter(binding -> owner.equals(binding.ownerAppCode()))
                        .map(BindingView::from)
                        .toList();
        return mapper.valueToTree(new BindingListResponse(items));
    }

    private JsonNode resolveDevice(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        DeviceResolveRequest request = read(input, DeviceResolveRequest.class);
        String kind = DeviceRules.requireKind(request.deviceKind());
        List<DeviceAccess.Device> kindDevices = devices().listActive(kind, owner);
        List<String> preferred = new ArrayList<>();
        if (request.scopeRefs() != null) {
            for (String scopeRef : request.scopeRefs()) {
                if (scopeRef == null || scopeRef.isBlank()) continue;
                devices().listActiveBindingsByScope(scopeRef.trim()).stream()
                        .filter(binding -> owner.equals(binding.ownerAppCode()))
                        .map(DeviceAccess.ScopeBinding::deviceId)
                        .forEach(preferred::add);
            }
        }
        DeviceRules.ResolveOutcome result = DeviceRules.resolve(kindDevices, preferred);
        return mapper.valueToTree(DeviceResolveResponse.from(result));
    }

    private JsonNode heartbeat(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        HeartbeatRequest request = read(input, HeartbeatRequest.class);
        OffsetDateTime seenAt = null;
        if (request.seenAt() != null && !request.seenAt().isBlank())
            seenAt = OffsetDateTime.parse(request.seenAt().trim());
        return mapper.valueToTree(
                DeviceView.from(
                        devices()
                                .recordHeartbeat(
                                        request.deviceId(), owner, request.presence(), seenAt)));
    }

    private JsonNode acceptCommand(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        CommandAcceptRequest request = read(input, CommandAcceptRequest.class);
        String commandId =
                request.commandId() == null || request.commandId().isBlank()
                        ? "cmd_" + UUID.randomUUID()
                        : request.commandId().trim();
        String payloadJson =
                request.payload() == null || request.payload().isNull()
                        ? "{}"
                        : request.payload().toString();
        DeviceAccess.Command stored =
                devices()
                        .appendAcceptedCommand(
                                commandId,
                                request.deviceId(),
                                owner,
                                request.commandType(),
                                payloadJson);
        return mapper.valueToTree(
                new CommandAcceptResponse(
                        true, stored.commandId(), stored.deviceId(), stored.status()));
    }

    private JsonNode getCommand(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        CommandGetRequest request = read(input, CommandGetRequest.class);
        return devices()
                .findCommand(request.commandId(), owner)
                .<JsonNode>map(command -> mapper.valueToTree(CommandGetResponse.found(command)))
                .orElseGet(() -> mapper.valueToTree(CommandGetResponse.missing()));
    }

    private JsonNode listAcceptedCommands(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        CommandListAcceptedRequest request = read(input, CommandListAcceptedRequest.class);
        int limit = request.limit() == null || request.limit() < 1 ? 50 : request.limit();
        List<CommandView> items =
                devices().listAcceptedCommands(request.deviceId(), owner, limit).stream()
                        .map(CommandView::from)
                        .toList();
        return mapper.valueToTree(new CommandListResponse(items));
    }

    private JsonNode completeCommand(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        CommandCompleteRequest request = read(input, CommandCompleteRequest.class);
        String resultJson =
                request.result() == null || request.result().isNull()
                        ? null
                        : request.result().toString();
        return mapper.valueToTree(
                CommandView.from(
                        devices()
                                .markCommandCompleted(
                                        request.commandId(),
                                        owner,
                                        request.expectedRevision(),
                                        resultJson)));
    }

    private JsonNode failCommand(JsonNode input, AuthenticatedContext context) {
        String owner = AppScope.requireOwnerAppCode();
        CommandCompleteRequest request = read(input, CommandCompleteRequest.class);
        String resultJson =
                request.result() == null || request.result().isNull()
                        ? null
                        : request.result().toString();
        return mapper.valueToTree(
                CommandView.from(
                        devices()
                                .markCommandFailed(
                                        request.commandId(),
                                        owner,
                                        request.expectedRevision(),
                                        resultJson)));
    }

    private void assertSecretIfPresent(String secretRef, String ownerAppCode) {
        if (secretRef == null || secretRef.isBlank()) return;
        secrets().assertUsableByOwnerApp(secretRef.trim(), ownerAppCode);
    }

    private DeviceAccess devices() {
        return pluginContext.service(SERVICE_DEVICE, DeviceAccess.class);
    }

    private SecretMaterialAccess secrets() {
        return pluginContext.service(SERVICE_SECRET, SecretMaterialAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record DeviceView(
            String deviceId,
            String displayName,
            String deviceKind,
            String externalRef,
            String credentialSecretRef,
            String ownerAppCode,
            String frameworkNodeId,
            String status,
            String presence,
            String lastSeenAt,
            long revision) {
        static DeviceView from(DeviceAccess.Device device) {
            return new DeviceView(
                    device.deviceId(),
                    device.displayName(),
                    device.deviceKind(),
                    device.externalRef(),
                    device.credentialSecretRef(),
                    device.ownerAppCode(),
                    device.frameworkNodeId(),
                    device.status(),
                    device.presence(),
                    device.lastSeenAt() == null ? null : device.lastSeenAt().toString(),
                    device.revision());
        }
    }

    private record DeviceListRequest(String deviceKind) {}

    private record DeviceListResponse(List<DeviceView> items) {}

    private record DeviceGetRequest(String deviceId) {}

    private record DeviceGetResponse(
            boolean found,
            String deviceId,
            String displayName,
            String deviceKind,
            String externalRef,
            String credentialSecretRef,
            String ownerAppCode,
            String frameworkNodeId,
            String status,
            String presence,
            String lastSeenAt,
            Long revision) {
        static DeviceGetResponse found(DeviceAccess.Device device) {
            return new DeviceGetResponse(
                    true,
                    device.deviceId(),
                    device.displayName(),
                    device.deviceKind(),
                    device.externalRef(),
                    device.credentialSecretRef(),
                    device.ownerAppCode(),
                    device.frameworkNodeId(),
                    device.status(),
                    device.presence(),
                    device.lastSeenAt() == null ? null : device.lastSeenAt().toString(),
                    device.revision());
        }

        static DeviceGetResponse missing() {
            return new DeviceGetResponse(
                    false, null, null, null, null, null, null, null, null, null, null, null);
        }
    }

    private record DeviceCreateRequest(
            String deviceId,
            String displayName,
            String deviceKind,
            String externalRef,
            String credentialSecretRef,
            String ownerAppCode) {}

    private record DeviceUpdateRequest(
            String deviceId,
            String displayName,
            String externalRef,
            String credentialSecretRef,
            long expectedRevision) {}

    private record DeviceDisableRequest(String deviceId, long expectedRevision) {}

    private record BindNodeRequest(
            String deviceId, String frameworkNodeId, long expectedRevision) {}

    private record ClearNodeRequest(String deviceId, long expectedRevision) {}

    private record BindScopeRequest(String scopeRef, String deviceId, String sourceNodeId) {}

    private record UnbindScopeRequest(String scopeRef, String deviceId, long expectedRevision) {}

    private record ReifyScopeRequest(
            String scopeRef, String deviceId, String sourceNodeId, long expectedRevision) {}

    private record MaterializeRelationRequest(
            String scopeRef, String deviceId, long expectedRevision) {}

    private record ListBindingsRequest(String scopeRef) {}

    private record DeviceResolveRequest(String deviceKind, List<String> scopeRefs) {}

    private record HeartbeatRequest(String deviceId, String presence, String seenAt) {}

    private record CommandAcceptRequest(
            String commandId, String deviceId, String commandType, JsonNode payload) {}

    private record CommandAcceptResponse(
            boolean accepted, String commandId, String deviceId, String status) {}

    private record CommandGetRequest(String commandId) {}

    private record CommandListAcceptedRequest(String deviceId, Integer limit) {}

    private record CommandCompleteRequest(
            String commandId, long expectedRevision, JsonNode result) {}

    private record CommandView(
            String commandId,
            String deviceId,
            String commandType,
            String payloadJson,
            String resultJson,
            String status,
            long revision) {
        static CommandView from(DeviceAccess.Command command) {
            return new CommandView(
                    command.commandId(),
                    command.deviceId(),
                    command.commandType(),
                    command.payloadJson(),
                    command.resultJson(),
                    command.status(),
                    command.revision());
        }
    }

    private record CommandListResponse(List<CommandView> items) {}

    private record CommandGetResponse(
            boolean found,
            String commandId,
            String deviceId,
            String commandType,
            String payloadJson,
            String resultJson,
            String status,
            Long revision) {
        static CommandGetResponse found(DeviceAccess.Command command) {
            return new CommandGetResponse(
                    true,
                    command.commandId(),
                    command.deviceId(),
                    command.commandType(),
                    command.payloadJson(),
                    command.resultJson(),
                    command.status(),
                    command.revision());
        }

        static CommandGetResponse missing() {
            return new CommandGetResponse(false, null, null, null, null, null, null, null);
        }
    }

    private record BindingView(
            String scopeRef,
            String deviceId,
            String sourceNodeId,
            String targetNodeId,
            String relationId,
            String status,
            long revision) {
        static BindingView from(DeviceAccess.ScopeBinding binding) {
            return new BindingView(
                    binding.scopeRef(),
                    binding.deviceId(),
                    binding.sourceNodeId(),
                    binding.targetNodeId(),
                    binding.relationId(),
                    binding.status(),
                    binding.revision());
        }
    }

    private record BindingListResponse(List<BindingView> items) {}

    private record DeviceResolveResponse(boolean configured, String reasonCode, DeviceView device) {
        static DeviceResolveResponse from(DeviceRules.ResolveOutcome result) {
            return new DeviceResolveResponse(
                    result.configured(),
                    result.reasonCode(),
                    result.device() == null ? null : DeviceView.from(result.device()));
        }
    }
}
