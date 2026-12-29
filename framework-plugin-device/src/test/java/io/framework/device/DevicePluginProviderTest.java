package io.framework.device;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApps;
import io.framework.api.device.DeviceAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DevicePluginProviderTest {
    private final DevicePluginProvider provider = new DevicePluginProvider();
    private final InMemoryDevices devices = new InMemoryDevices();
    private final PluginContext context =
            new PluginContext() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    if (DevicePluginProvider.SERVICE_DEVICE.equals(serviceId)) return (T) devices;
                    if (DevicePluginProvider.SERVICE_SECRET.equals(serviceId))
                        return (T)
                                new SecretMaterialAccess() {
                                    @Override
                                    public void assertRegistered(String secretRef) {}

                                    @Override
                                    public void assertUsableByOwnerApp(
                                            String secretRef, String ownerAppCode) {}

                                    @Override
                                    public boolean hasMaterial(String secretRef) {
                                        return false;
                                    }

                                    @Override
                                    public String resolvePlaintextForOwner(
                                            String secretRef, String ownerAppCode) {
                                        return "unused";
                                    }
                                };
                    throw new IllegalStateException("unexpected " + serviceId);
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
    private static final String OWNER = "demo.app";
    private final AuthenticatedContext auth =
            new AuthenticatedContext(
                    null,
                    null,
                    null,
                    Map.of(
                            CallerApps.ATTR_APP_NODE_ID,
                            UUID.fromString("00000000-0000-4000-8000-000000000222").toString(),
                            CallerApps.ATTR_APP_CODE,
                            OWNER));

    @BeforeEach
    void enterAppScope() {
        AppScope.enter(auth);
    }

    @AfterEach
    void clearAppScope() {
        AppScope.clear();
    }

    @Test
    void contributesDeviceActions() {
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(
                                Collectors.toMap(
                                        NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        Map<String, ?> handlers =
                byKey.get(DevicePluginProvider.DEVICE_CONTRIBUTION_KEY).handlers();
        assertTrue(handlers.containsKey(DevicePluginProvider.ACTION_CREATE));
        assertTrue(handlers.containsKey(DevicePluginProvider.ACTION_RESOLVE));
        assertTrue(handlers.containsKey(DevicePluginProvider.ACTION_BIND_SCOPE));
        assertTrue(handlers.containsKey(DevicePluginProvider.ACTION_REIFY_SCOPE));
        assertTrue(handlers.containsKey(DevicePluginProvider.ACTION_MATERIALIZE_RELATION));
        assertTrue(handlers.containsKey(DevicePluginProvider.ACTION_HEARTBEAT));
        assertTrue(handlers.containsKey(DevicePluginProvider.ACTION_COMMAND_ACCEPT));
        assertTrue(handlers.containsKey(DevicePluginProvider.ACTION_COMMAND_COMPLETE));
    }

    @Test
    void reifyScopeAutoMaterializesAndUnbindRevokes() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(DevicePluginProvider.ACTION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("deviceId", "dev.term.reify")
                                .put("displayName", "Term")
                                .put("deviceKind", "TERMINAL")
                                .put("ownerAppCode", "demo.app"),
                        auth);
        handlers.get(DevicePluginProvider.ACTION_BIND_NODE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("deviceId", "dev.term.reify")
                                .put("frameworkNodeId", "22222222-2222-2222-2222-222222222222")
                                .put("expectedRevision", 1),
                        auth);
        handlers.get(DevicePluginProvider.ACTION_BIND_SCOPE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("scopeRef", "11111111-1111-1111-1111-111111111111")
                                .put("deviceId", "dev.term.reify"),
                        auth);

        var reified =
                handlers.get(DevicePluginProvider.ACTION_REIFY_SCOPE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("scopeRef", "11111111-1111-1111-1111-111111111111")
                                        .put("deviceId", "dev.term.reify")
                                        .put("sourceNodeId", "11111111-1111-1111-1111-111111111111")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("11111111-1111-1111-1111-111111111111", reified.path("sourceNodeId").asText());
        assertEquals("22222222-2222-2222-2222-222222222222", reified.path("targetNodeId").asText());
        assertEquals("33333333-3333-3333-3333-333333333333", reified.path("relationId").asText());
        assertEquals(3, reified.path("revision").asLong());

        var unbound =
                handlers.get(DevicePluginProvider.ACTION_UNBIND_SCOPE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("scopeRef", "11111111-1111-1111-1111-111111111111")
                                        .put("deviceId", "dev.term.reify")
                                        .put("expectedRevision", 3),
                                auth);
        assertEquals("DISABLED", unbound.path("status").asText());
        assertEquals("33333333-3333-3333-3333-333333333333", unbound.path("relationId").asText());
        assertTrue(devices.revokedRelationIds.contains("33333333-3333-3333-3333-333333333333"));
    }

    @Test
    void createsBindsAndResolvesByCallerOrderedScopes() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(DevicePluginProvider.ACTION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("deviceId", "dev.printer.a")
                                .put("displayName", "Printer A")
                                .put("deviceKind", "PRINTER")
                                .put("ownerAppCode", "demo.app"),
                        auth);
        handlers.get(DevicePluginProvider.ACTION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("deviceId", "dev.printer.b")
                                .put("displayName", "Printer B")
                                .put("deviceKind", "PRINTER")
                                .put("ownerAppCode", "demo.app"),
                        auth);

        handlers.get(DevicePluginProvider.ACTION_BIND_SCOPE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("scopeRef", "scope.store")
                                .put("deviceId", "dev.printer.b"),
                        auth);
        handlers.get(DevicePluginProvider.ACTION_BIND_SCOPE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("scopeRef", "scope.platform")
                                .put("deviceId", "dev.printer.a"),
                        auth);

        var resolved =
                handlers.get(DevicePluginProvider.ACTION_RESOLVE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("deviceKind", "PRINTER")
                                        .set(
                                                "scopeRefs",
                                                JsonNodeFactory.instance
                                                        .arrayNode()
                                                        .add("scope.store")
                                                        .add("scope.platform")),
                                auth);
        assertTrue(resolved.path("configured").asBoolean());
        assertEquals("BOUND", resolved.path("reasonCode").asText());
        assertEquals("dev.printer.b", resolved.path("device").path("deviceId").asText());

        var unbound =
                handlers.get(DevicePluginProvider.ACTION_RESOLVE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("deviceKind", "TERMINAL")
                                        .set(
                                                "scopeRefs",
                                                JsonNodeFactory.instance
                                                        .arrayNode()
                                                        .add("scope.store")),
                                auth);
        assertFalse(unbound.path("configured").asBoolean());
        assertEquals("UNBOUND", unbound.path("reasonCode").asText());
    }

    @Test
    void updatesAndDisablesDevice() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(DevicePluginProvider.ACTION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("deviceId", "dev.term.1")
                                .put("displayName", "Terminal")
                                .put("deviceKind", "TERMINAL")
                                .put("ownerAppCode", "demo.app"),
                        auth);
        var updated =
                handlers.get(DevicePluginProvider.ACTION_UPDATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("deviceId", "dev.term.1")
                                        .put("displayName", "Terminal v2")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals("Terminal v2", updated.path("displayName").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled =
                handlers.get(DevicePluginProvider.ACTION_DISABLE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("deviceId", "dev.term.1")
                                        .put("expectedRevision", 2),
                                auth);
        assertEquals("DISABLED", disabled.path("status").asText());
        assertEquals(
                0,
                handlers.get(DevicePluginProvider.ACTION_LIST)
                        .handle(
                                JsonNodeFactory.instance.objectNode().put("deviceKind", "TERMINAL"),
                                auth)
                        .path("items")
                        .size());
    }

    @Test
    void heartbeatUpdatesPresenceWithoutBumpingRevision() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(DevicePluginProvider.ACTION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("deviceId", "dev.gw.1")
                                .put("displayName", "Gateway")
                                .put("deviceKind", "GATEWAY")
                                .put("ownerAppCode", "demo.app"),
                        auth);

        var beat =
                handlers.get(DevicePluginProvider.ACTION_HEARTBEAT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("deviceId", "dev.gw.1")
                                        .put("presence", "ONLINE"),
                                auth);
        assertEquals("ONLINE", beat.path("presence").asText());
        assertEquals(1, beat.path("revision").asLong());
        assertFalse(beat.path("lastSeenAt").isNull());

        var again =
                handlers.get(DevicePluginProvider.ACTION_HEARTBEAT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("deviceId", "dev.gw.1")
                                        .put("presence", "OFFLINE"),
                                auth);
        assertEquals("OFFLINE", again.path("presence").asText());
        assertEquals(1, again.path("revision").asLong());
    }

    @Test
    void acceptsListsAndCompletesCommands() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        handlers.get(DevicePluginProvider.ACTION_CREATE)
                .handle(
                        JsonNodeFactory.instance
                                .objectNode()
                                .put("deviceId", "dev.term.cmd")
                                .put("displayName", "Terminal")
                                .put("deviceKind", "TERMINAL")
                                .put("ownerAppCode", "demo.app"),
                        auth);

        var accepted =
                handlers.get(DevicePluginProvider.ACTION_COMMAND_ACCEPT)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("commandId", "cmd_1")
                                        .put("deviceId", "dev.term.cmd")
                                        .put("commandType", "REBOOT")
                                        .set(
                                                "payload",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("delaySec", 1)),
                                auth);
        assertTrue(accepted.path("accepted").asBoolean());
        assertEquals("ACCEPTED", accepted.path("status").asText());

        var listed =
                handlers.get(DevicePluginProvider.ACTION_COMMAND_LIST_ACCEPTED)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("deviceId", "dev.term.cmd"),
                                auth);
        assertEquals(1, listed.path("items").size());
        assertEquals("cmd_1", listed.path("items").get(0).path("commandId").asText());

        var completed =
                handlers.get(DevicePluginProvider.ACTION_COMMAND_COMPLETE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("commandId", "cmd_1")
                                        .put("expectedRevision", 1)
                                        .set(
                                                "result",
                                                JsonNodeFactory.instance
                                                        .objectNode()
                                                        .put("ok", true)),
                                auth);
        assertEquals("COMPLETED", completed.path("status").asText());
        assertEquals(2, completed.path("revision").asLong());
        assertEquals(
                0,
                handlers.get(DevicePluginProvider.ACTION_COMMAND_LIST_ACCEPTED)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("deviceId", "dev.term.cmd"),
                                auth)
                        .path("items")
                        .size());
    }

    private static final class InMemoryDevices implements DeviceAccess {
        private final Map<String, Device> devices = new ConcurrentHashMap<>();
        private final Map<String, ScopeBinding> bindings = new ConcurrentHashMap<>();
        private final Map<String, Command> commands = new ConcurrentHashMap<>();
        final Set<String> revokedRelationIds = ConcurrentHashMap.newKeySet();

        private static String deviceKey(String ownerAppCode, String deviceId) {
            return ownerAppCode + "\0" + deviceId;
        }

        private static String bindingKey(String ownerAppCode, String scope, String device) {
            return ownerAppCode + "\0" + scope + "\0" + device;
        }

        private static String commandKey(String ownerAppCode, String commandId) {
            return ownerAppCode + "\0" + commandId;
        }

        @Override
        public Device create(
                String deviceId,
                String displayName,
                String deviceKind,
                String externalRef,
                String credentialSecretRef,
                String ownerAppCode) {
            OffsetDateTime now = OffsetDateTime.now();
            Device device =
                    new Device(
                            deviceId,
                            displayName,
                            deviceKind,
                            blank(externalRef),
                            blank(credentialSecretRef),
                            ownerAppCode,
                            null,
                            STATUS_ACTIVE,
                            PRESENCE_UNKNOWN,
                            null,
                            1L,
                            now,
                            now);
            devices.put(deviceKey(ownerAppCode, deviceId), device);
            return device;
        }

        @Override
        public Device update(
                String deviceId,
                String displayName,
                String externalRef,
                String credentialSecretRef,
                long expectedRevision,
                String ownerAppCode) {
            Device current = requireActive(deviceId, ownerAppCode);
            if (current.revision() != expectedRevision)
                throw new IllegalStateException("revision conflict");
            Device next =
                    new Device(
                            current.deviceId(),
                            displayName,
                            current.deviceKind(),
                            blank(externalRef),
                            blank(credentialSecretRef),
                            current.ownerAppCode(),
                            current.frameworkNodeId(),
                            current.status(),
                            current.presence(),
                            current.lastSeenAt(),
                            current.revision() + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            devices.put(deviceKey(ownerAppCode, deviceId), next);
            return next;
        }

        @Override
        public Device disable(String deviceId, long expectedRevision, String ownerAppCode) {
            Device current = requireActive(deviceId, ownerAppCode);
            if (current.revision() != expectedRevision)
                throw new IllegalStateException("revision conflict");
            Device next =
                    new Device(
                            current.deviceId(),
                            current.displayName(),
                            current.deviceKind(),
                            current.externalRef(),
                            current.credentialSecretRef(),
                            current.ownerAppCode(),
                            current.frameworkNodeId(),
                            STATUS_DISABLED,
                            current.presence(),
                            current.lastSeenAt(),
                            current.revision() + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            devices.put(deviceKey(ownerAppCode, deviceId), next);
            return next;
        }

        @Override
        public Device bindFrameworkNode(
                String deviceId,
                String frameworkNodeId,
                long expectedRevision,
                String ownerAppCode) {
            Device current = requireActive(deviceId, ownerAppCode);
            if (current.revision() != expectedRevision)
                throw new IllegalStateException("revision conflict");
            Device next =
                    new Device(
                            current.deviceId(),
                            current.displayName(),
                            current.deviceKind(),
                            current.externalRef(),
                            current.credentialSecretRef(),
                            current.ownerAppCode(),
                            frameworkNodeId,
                            current.status(),
                            current.presence(),
                            current.lastSeenAt(),
                            current.revision() + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            devices.put(deviceKey(ownerAppCode, deviceId), next);
            return next;
        }

        @Override
        public Device clearFrameworkNode(
                String deviceId, long expectedRevision, String ownerAppCode) {
            Device current = requireActive(deviceId, ownerAppCode);
            if (current.revision() != expectedRevision)
                throw new IllegalStateException("revision conflict");
            Device next =
                    new Device(
                            current.deviceId(),
                            current.displayName(),
                            current.deviceKind(),
                            current.externalRef(),
                            current.credentialSecretRef(),
                            current.ownerAppCode(),
                            null,
                            current.status(),
                            current.presence(),
                            current.lastSeenAt(),
                            current.revision() + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            devices.put(deviceKey(ownerAppCode, deviceId), next);
            return next;
        }

        @Override
        public List<Device> listActive(String deviceKind, String ownerAppCode) {
            return devices.values().stream()
                    .filter(d -> STATUS_ACTIVE.equals(d.status()))
                    .filter(d -> ownerAppCode == null || ownerAppCode.equals(d.ownerAppCode()))
                    .filter(
                            d ->
                                    deviceKind == null
                                            || deviceKind.isBlank()
                                            || deviceKind.equals(d.deviceKind()))
                    .sorted((a, b) -> a.deviceId().compareTo(b.deviceId()))
                    .toList();
        }

        @Override
        public Optional<Device> find(String deviceId, String ownerAppCode) {
            return Optional.ofNullable(devices.get(deviceKey(ownerAppCode, deviceId)));
        }

        @Override
        public Optional<Device> findActive(String deviceId, String ownerAppCode) {
            return find(deviceId, ownerAppCode).filter(d -> STATUS_ACTIVE.equals(d.status()));
        }

        @Override
        public Optional<Device> findActive(String deviceId) {
            List<Device> matches =
                    devices.values().stream()
                            .filter(
                                    d ->
                                            deviceId.equals(d.deviceId())
                                                    && STATUS_ACTIVE.equals(d.status()))
                            .toList();
            return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
        }

        @Override
        public ScopeBinding bindScope(
                String scopeRef, String deviceId, String ownerAppCode, String sourceNodeId) {
            Device device = requireActive(deviceId, ownerAppCode);
            OffsetDateTime now = OffsetDateTime.now();
            String source = blank(sourceNodeId);
            String target = source == null ? null : device.frameworkNodeId();
            ScopeBinding binding =
                    new ScopeBinding(
                            scopeRef,
                            deviceId,
                            ownerAppCode,
                            source,
                            target,
                            null,
                            STATUS_ACTIVE,
                            1L,
                            now,
                            now);
            bindings.put(bindingKey(ownerAppCode, scopeRef, deviceId), binding);
            return source == null
                    ? binding
                    : materializeRelation(scopeRef, deviceId, ownerAppCode, binding.revision());
        }

        @Override
        public ScopeBinding unbindScope(
                String scopeRef, String deviceId, String ownerAppCode, long expectedRevision) {
            ScopeBinding current = bindings.get(bindingKey(ownerAppCode, scopeRef, deviceId));
            if (current == null || current.revision() != expectedRevision)
                throw new IllegalStateException("binding conflict");
            if (current.relationId() != null) revokedRelationIds.add(current.relationId());
            ScopeBinding next =
                    new ScopeBinding(
                            current.scopeRef(),
                            current.deviceId(),
                            current.ownerAppCode(),
                            current.sourceNodeId(),
                            current.targetNodeId(),
                            current.relationId(),
                            STATUS_DISABLED,
                            current.revision() + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            bindings.put(bindingKey(ownerAppCode, scopeRef, deviceId), next);
            return next;
        }

        @Override
        public ScopeBinding reifyScope(
                String scopeRef,
                String deviceId,
                String ownerAppCode,
                String sourceNodeId,
                long expectedRevision) {
            Device device = requireActive(deviceId, ownerAppCode);
            ScopeBinding current = bindings.get(bindingKey(ownerAppCode, scopeRef, deviceId));
            ScopeBinding projected =
                    new ScopeBinding(
                            scopeRef,
                            deviceId,
                            ownerAppCode,
                            sourceNodeId,
                            device.frameworkNodeId(),
                            current == null ? null : current.relationId(),
                            STATUS_ACTIVE,
                            expectedRevision + 1,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            bindings.put(bindingKey(ownerAppCode, scopeRef, deviceId), projected);
            return materializeRelation(scopeRef, deviceId, ownerAppCode, projected.revision());
        }

        @Override
        public ScopeBinding materializeRelation(
                String scopeRef, String deviceId, String ownerAppCode, long expectedRevision) {
            ScopeBinding current = bindings.get(bindingKey(ownerAppCode, scopeRef, deviceId));
            if (current == null || !STATUS_ACTIVE.equals(current.status()))
                throw new IllegalArgumentException("binding not found or inactive");
            if (current.sourceNodeId() == null || current.targetNodeId() == null)
                throw new IllegalArgumentException("node projections required");
            if (current.revision() != expectedRevision)
                throw new IllegalStateException("binding conflict");
            ScopeBinding next =
                    new ScopeBinding(
                            scopeRef,
                            deviceId,
                            ownerAppCode,
                            current.sourceNodeId(),
                            current.targetNodeId(),
                            "33333333-3333-3333-3333-333333333333",
                            STATUS_ACTIVE,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            bindings.put(bindingKey(ownerAppCode, scopeRef, deviceId), next);
            return next;
        }

        @Override
        public List<ScopeBinding> listActiveBindingsByScope(String scopeRef) {
            List<ScopeBinding> items = new ArrayList<>();
            for (ScopeBinding binding : bindings.values()) {
                if (scopeRef.equals(binding.scopeRef()) && STATUS_ACTIVE.equals(binding.status()))
                    items.add(binding);
            }
            return items;
        }

        @Override
        public Device recordHeartbeat(
                String deviceId, String ownerAppCode, String presence, OffsetDateTime seenAt) {
            Device current = requireActive(deviceId, ownerAppCode);
            String code =
                    presence == null || presence.isBlank() ? PRESENCE_ONLINE : presence.trim();
            OffsetDateTime seen = seenAt == null ? OffsetDateTime.now() : seenAt;
            Device next =
                    new Device(
                            current.deviceId(),
                            current.displayName(),
                            current.deviceKind(),
                            current.externalRef(),
                            current.credentialSecretRef(),
                            current.ownerAppCode(),
                            current.frameworkNodeId(),
                            current.status(),
                            code,
                            seen,
                            current.revision(),
                            current.createdAt(),
                            OffsetDateTime.now());
            devices.put(deviceKey(ownerAppCode, deviceId), next);
            return next;
        }

        @Override
        public Command appendAcceptedCommand(
                String commandId,
                String deviceId,
                String ownerAppCode,
                String commandType,
                String payloadJson) {
            requireActive(deviceId, ownerAppCode);
            OffsetDateTime now = OffsetDateTime.now();
            Command command =
                    new Command(
                            commandId,
                            deviceId,
                            ownerAppCode,
                            commandType,
                            payloadJson == null || payloadJson.isBlank() ? "{}" : payloadJson,
                            null,
                            COMMAND_ACCEPTED,
                            1L,
                            now,
                            now);
            commands.put(commandKey(ownerAppCode, commandId), command);
            return command;
        }

        @Override
        public Optional<Command> findCommand(String commandId, String ownerAppCode) {
            return Optional.ofNullable(commands.get(commandKey(ownerAppCode, commandId)));
        }

        @Override
        public List<Command> listAcceptedCommands(String deviceId, String ownerAppCode, int limit) {
            return commands.values().stream()
                    .filter(c -> ownerAppCode.equals(c.ownerAppCode()))
                    .filter(
                            c ->
                                    deviceId.equals(c.deviceId())
                                            && COMMAND_ACCEPTED.equals(c.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public List<Command> listAcceptedCommands(int limit) {
            return commands.values().stream()
                    .filter(c -> COMMAND_ACCEPTED.equals(c.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Command markCommandDispatched(
                String commandId, String ownerAppCode, long expectedRevision) {
            return transition(
                    commandId,
                    ownerAppCode,
                    expectedRevision,
                    COMMAND_DISPATCHED,
                    null,
                    Set.of(COMMAND_ACCEPTED));
        }

        @Override
        public List<Command> listDispatchedOlderThan(OffsetDateTime updatedBefore, int limit) {
            return commands.values().stream()
                    .filter(
                            c ->
                                    COMMAND_DISPATCHED.equals(c.status())
                                            && c.updatedAt().isBefore(updatedBefore))
                    .limit(limit)
                    .toList();
        }

        @Override
        public Command markCommandCompleted(
                String commandId, String ownerAppCode, long expectedRevision, String resultJson) {
            return transition(
                    commandId,
                    ownerAppCode,
                    expectedRevision,
                    COMMAND_COMPLETED,
                    resultJson,
                    Set.of(COMMAND_ACCEPTED, COMMAND_DISPATCHED));
        }

        @Override
        public Command markCommandFailed(
                String commandId, String ownerAppCode, long expectedRevision, String resultJson) {
            return transition(
                    commandId,
                    ownerAppCode,
                    expectedRevision,
                    COMMAND_FAILED,
                    resultJson,
                    Set.of(COMMAND_ACCEPTED, COMMAND_DISPATCHED));
        }

        private Command transition(
                String commandId,
                String ownerAppCode,
                long expectedRevision,
                String status,
                String resultJson,
                Set<String> fromStatuses) {
            Command current = commands.get(commandKey(ownerAppCode, commandId));
            if (current == null
                    || current.revision() != expectedRevision
                    || !fromStatuses.contains(current.status()))
                throw new IllegalStateException("command conflict");
            Command next =
                    new Command(
                            current.commandId(),
                            current.deviceId(),
                            current.ownerAppCode(),
                            current.commandType(),
                            current.payloadJson(),
                            resultJson,
                            status,
                            current.revision() + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            commands.put(commandKey(ownerAppCode, commandId), next);
            return next;
        }

        private Device requireActive(String deviceId, String ownerAppCode) {
            return findActive(deviceId, ownerAppCode)
                    .orElseThrow(() -> new IllegalStateException("inactive"));
        }

        private static String blank(String value) {
            return value == null || value.isBlank() ? null : value;
        }
    }
}
