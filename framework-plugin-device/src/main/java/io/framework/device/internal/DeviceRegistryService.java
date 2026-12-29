package io.framework.device.internal;

import static io.framework.device.internal.DeviceTables.DEVICE;
import static io.framework.device.internal.DeviceTables.DEVICE_ID_COL;
import static io.framework.device.internal.DeviceTables.OWNER_APP_CODE;
import static io.framework.device.internal.DeviceTables.STATUS;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.device.DeviceAccess;
import io.framework.api.node.ManagedNodeRelations;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 设备目录、scope 绑定、心跳和公开事务入口；命令账本委托给插件内的 DeviceCommandStore。 */
@Service
public class DeviceRegistryService implements DeviceAccess {

    private static final Pattern SCOPE_REF = Pattern.compile("^[\\w.:@/-]{1,128}$");

    private static final Field<String> DISPLAY_NAME =
            DSL.field(DSL.name("display_name"), String.class);

    private static final Field<String> DEVICE_KIND =
            DSL.field(DSL.name("device_kind"), String.class);

    private static final Field<String> EXTERNAL_REF =
            DSL.field(DSL.name("external_ref"), String.class);

    private static final Field<String> CREDENTIAL_SECRET_REF =
            DSL.field(DSL.name("credential_secret_ref"), String.class);

    private static final Field<String> FRAMEWORK_NODE_ID =
            DSL.field(DSL.name("framework_node_id"), String.class);

    private static final Field<String> PRESENCE = DSL.field(DSL.name("presence"), String.class);

    private static final Field<OffsetDateTime> LAST_SEEN_AT =
            DSL.field(DSL.name("last_seen_at"), OffsetDateTime.class);

    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);

    private static final Field<OffsetDateTime> CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    private static final Field<OffsetDateTime> UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> USE = DSL.table(DSL.name("fw_plugin_device_use"));

    private static final Field<String> USE_SCOPE_REF =
            DSL.field(DSL.name("scope_ref"), String.class);

    private static final Field<String> USE_DEVICE_ID =
            DSL.field(DSL.name("device_id"), String.class);

    private static final Field<String> USE_OWNER_APP_CODE =
            DSL.field(DSL.name("owner_app_code"), String.class);

    private static final Field<String> USE_SOURCE_NODE_ID =
            DSL.field(DSL.name("source_node_id"), String.class);

    private static final Field<String> USE_TARGET_NODE_ID =
            DSL.field(DSL.name("target_node_id"), String.class);

    private static final Field<UUID> USE_RELATION_ID =
            DSL.field(DSL.name("relation_id"), UUID.class);

    private static final Field<String> USE_STATUS = DSL.field(DSL.name("status"), String.class);

    private static final Field<Long> USE_REVISION = DSL.field(DSL.name("revision"), Long.class);

    private static final Field<OffsetDateTime> USE_CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    private static final Field<OffsetDateTime> USE_UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private final DSLContext dsl;

    private final ManagedNodeRelations nodeRelations;

    private final ObjectMapper objectMapper;

    public DeviceRegistryService(
            DSLContext dsl, ManagedNodeRelations nodeRelations, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.nodeRelations = nodeRelations;
        this.objectMapper = objectMapper;
        this.commands = new DeviceCommandStore(dsl);
    }

    @Override
    @Transactional
    public Device create(
            String deviceId,
            String displayName,
            String deviceKind,
            String externalRef,
            String credentialSecretRef,
            String ownerAppCode) {
        String id = DeviceCommandStore.requireDeviceId(deviceId);
        String name = requireDisplayName(displayName);
        String kind = requireKind(deviceKind);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        String external = DeviceCommandStore.blankToNull(externalRef);
        String secret = DeviceCommandStore.blankToNull(credentialSecretRef);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(DEVICE)
                        .where(OWNER_APP_CODE.eq(owner).and(DEVICE_ID_COL.eq(id)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(DEVICE)
                .set(DEVICE_ID_COL, id)
                .set(DISPLAY_NAME, name)
                .set(DEVICE_KIND, kind)
                .set(EXTERNAL_REF, external)
                .set(CREDENTIAL_SECRET_REF, secret)
                .set(OWNER_APP_CODE, owner)
                .setNull(FRAMEWORK_NODE_ID)
                .set(STATUS, DeviceCodes.STATUS_ACTIVE)
                .set(PRESENCE, DeviceCodes.PRESENCE_UNKNOWN)
                .setNull(LAST_SEEN_AT)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Device update(
            String deviceId,
            String displayName,
            String externalRef,
            String credentialSecretRef,
            long expectedRevision,
            String ownerAppCode) {
        String id = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        String name = requireDisplayName(displayName);
        int updated =
                dsl.update(DEVICE)
                        .set(DISPLAY_NAME, name)
                        .set(EXTERNAL_REF, DeviceCommandStore.blankToNull(externalRef))
                        .set(
                                CREDENTIAL_SECRET_REF,
                                DeviceCommandStore.blankToNull(credentialSecretRef))
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(DEVICE_ID_COL.eq(id))
                                        .and(STATUS.eq(DeviceCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Device disable(String deviceId, long expectedRevision, String ownerAppCode) {
        String id = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        int updated =
                dsl.update(DEVICE)
                        .set(STATUS, DeviceCodes.STATUS_DISABLED)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(DEVICE_ID_COL.eq(id))
                                        .and(STATUS.eq(DeviceCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Device bindFrameworkNode(
            String deviceId, String frameworkNodeId, long expectedRevision, String ownerAppCode) {
        String id = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        String nodeId = requireNodeId(frameworkNodeId);
        requireActiveForUpdate(id, owner, expectedRevision);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(DEVICE)
                        .where(
                                FRAMEWORK_NODE_ID
                                        .eq(nodeId)
                                        .and(
                                                DSL.not(
                                                        OWNER_APP_CODE
                                                                .eq(owner)
                                                                .and(DEVICE_ID_COL.eq(id)))))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "frameworkNodeId already bound");
        int updated =
                dsl.update(DEVICE)
                        .set(FRAMEWORK_NODE_ID, nodeId)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(DEVICE_ID_COL.eq(id))
                                        .and(STATUS.eq(DeviceCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Device clearFrameworkNode(String deviceId, long expectedRevision, String ownerAppCode) {
        String id = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        int updated =
                dsl.update(DEVICE)
                        .setNull(FRAMEWORK_NODE_ID)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(DEVICE_ID_COL.eq(id))
                                        .and(STATUS.eq(DeviceCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Device> listActive(String deviceKind, String ownerAppCode) {
        var condition = STATUS.eq(DeviceCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(OWNER_APP_CODE.eq(ownerFilter));
        if (deviceKind != null && !deviceKind.isBlank())
            condition = condition.and(DEVICE_KIND.eq(requireKind(deviceKind)));
        return dsl.selectFrom(DEVICE)
                .where(condition)
                .orderBy(OWNER_APP_CODE.asc(), DEVICE_ID_COL.asc())
                .fetch(this::mapDevice);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Device> findActive(String deviceId) {
        String id = DeviceCommandStore.requireDeviceId(deviceId);
        var rows =
                dsl.selectFrom(DEVICE)
                        .where(DEVICE_ID_COL.eq(id).and(STATUS.eq(DeviceCodes.STATUS_ACTIVE)))
                        .fetch(this::mapDevice);
        if (rows.size() != 1) return Optional.empty();
        return Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Device> findActive(String deviceId, String ownerAppCode) {
        return find(deviceId, ownerAppCode)
                .filter(d -> DeviceCodes.STATUS_ACTIVE.equals(d.status()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Device> find(String deviceId, String ownerAppCode) {
        if (ownerAppCode == null || ownerAppCode.isBlank()) return Optional.empty();
        String id = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = ownerAppCode.trim();
        return Optional.ofNullable(
                        dsl.selectFrom(DEVICE)
                                .where(OWNER_APP_CODE.eq(owner).and(DEVICE_ID_COL.eq(id)))
                                .fetchOne())
                .map(this::mapDevice);
    }

    @Override
    @Transactional
    public ScopeBinding bindScope(
            String scopeRef, String deviceId, String ownerAppCode, String sourceNodeId) {
        String scope = requireScopeRef(scopeRef);
        String device = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        Device active =
                findActive(device, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "deviceId not found or inactive"));
        String source = DeviceCommandStore.blankToNull(sourceNodeId);
        String target = null;
        if (source != null) {
            if (active.frameworkNodeId() == null || active.frameworkNodeId().isBlank())
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "device frameworkNodeId required when sourceNodeId is set");
            target = active.frameworkNodeId();
        }
        OffsetDateTime now = OffsetDateTime.now();
        Record existing =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_DEVICE_ID.eq(device)))
                        .forUpdate()
                        .fetchOne();
        if (existing != null) {
            if (DeviceCodes.STATUS_ACTIVE.equals(existing.get(USE_STATUS)))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding already active");
            var update =
                    dsl.update(USE)
                            .set(USE_STATUS, DeviceCodes.STATUS_ACTIVE)
                            .set(USE_REVISION, existing.get(USE_REVISION) + 1)
                            .set(USE_UPDATED_AT, now);
            if (source != null)
                update.set(USE_SOURCE_NODE_ID, source).set(USE_TARGET_NODE_ID, target);
            else update.setNull(USE_SOURCE_NODE_ID).setNull(USE_TARGET_NODE_ID);
            int updated =
                    update.where(
                                    USE_OWNER_APP_CODE
                                            .eq(owner)
                                            .and(USE_SCOPE_REF.eq(scope))
                                            .and(USE_DEVICE_ID.eq(device))
                                            .and(USE_REVISION.eq(existing.get(USE_REVISION))))
                            .execute();
            if (updated != 1)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
            ScopeBinding bound = bindingOf(scope, device, owner);
            return source == null
                    ? bound
                    : materializeRelation(scope, device, owner, bound.revision());
        }
        var insert =
                dsl.insertInto(USE)
                        .set(USE_SCOPE_REF, scope)
                        .set(USE_DEVICE_ID, device)
                        .set(USE_OWNER_APP_CODE, owner)
                        .set(USE_STATUS, DeviceCodes.STATUS_ACTIVE)
                        .set(USE_REVISION, 1L)
                        .set(USE_CREATED_AT, now)
                        .set(USE_UPDATED_AT, now);
        if (source != null)
            insert = insert.set(USE_SOURCE_NODE_ID, source).set(USE_TARGET_NODE_ID, target);
        else insert = insert.setNull(USE_SOURCE_NODE_ID).setNull(USE_TARGET_NODE_ID);
        insert.execute();
        ScopeBinding bound = bindingOf(scope, device, owner);
        return source == null ? bound : materializeRelation(scope, device, owner, bound.revision());
    }

    @Override
    @Transactional
    public ScopeBinding unbindScope(
            String scopeRef, String deviceId, String ownerAppCode, long expectedRevision) {
        String scope = requireScopeRef(scopeRef);
        String device = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record current =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_DEVICE_ID.eq(device)))
                        .forUpdate()
                        .fetchOne();
        if (current == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Binding not found");
        if (!DeviceCodes.STATUS_ACTIVE.equals(current.get(USE_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding is not active");
        Long revision = current.get(USE_REVISION);
        if (revision == null || revision != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        UUID relationId = current.get(USE_RELATION_ID);
        if (relationId != null) nodeRelations.revokePlatformManagedIfPresent(relationId);
        int updated =
                dsl.update(USE)
                        .set(USE_STATUS, DeviceCodes.STATUS_DISABLED)
                        .set(USE_REVISION, expectedRevision + 1)
                        .set(USE_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_DEVICE_ID.eq(device))
                                        .and(USE_STATUS.eq(DeviceCodes.STATUS_ACTIVE))
                                        .and(USE_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        Record row =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_DEVICE_ID.eq(device)))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Binding not found");
        return mapBinding(row);
    }

    @Override
    @Transactional
    public ScopeBinding reifyScope(
            String scopeRef,
            String deviceId,
            String ownerAppCode,
            String sourceNodeId,
            long expectedRevision) {
        String scope = requireScopeRef(scopeRef);
        String device = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        String source = requireProjectedNodeId(sourceNodeId, "sourceNodeId");
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Device active =
                findActive(device, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "deviceId not found or inactive"));
        if (active.frameworkNodeId() == null || active.frameworkNodeId().isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "device frameworkNodeId is required");
        int updated =
                dsl.update(USE)
                        .set(USE_SOURCE_NODE_ID, source)
                        .set(USE_TARGET_NODE_ID, active.frameworkNodeId())
                        .set(USE_REVISION, expectedRevision + 1)
                        .set(USE_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_DEVICE_ID.eq(device))
                                        .and(USE_STATUS.eq(DeviceCodes.STATUS_ACTIVE))
                                        .and(USE_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        return materializeRelation(scope, device, owner, expectedRevision + 1);
    }

    @Override
    @Transactional
    public ScopeBinding materializeRelation(
            String scopeRef, String deviceId, String ownerAppCode, long expectedRevision) {
        String scope = requireScopeRef(scopeRef);
        String device = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_DEVICE_ID.eq(device)))
                        .forUpdate()
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Binding not found");
        if (!DeviceCodes.STATUS_ACTIVE.equals(row.get(USE_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding is not active");
        Long currentRevision = row.get(USE_REVISION);
        if (currentRevision == null || currentRevision != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        String sourceText = row.get(USE_SOURCE_NODE_ID);
        String targetText = row.get(USE_TARGET_NODE_ID);
        if (sourceText == null
                || sourceText.isBlank()
                || targetText == null
                || targetText.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "sourceNodeId and targetNodeId projections are required");
        Device active =
                findActive(device, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.BAD_REQUEST,
                                                "deviceId not found or inactive"));
        if (active.frameworkNodeId() == null || !active.frameworkNodeId().equals(targetText))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "device frameworkNodeId must match targetNodeId projection");
        UUID sourceNodeUuid = parseUuid(sourceText, "sourceNodeId");
        UUID targetNodeUuid = parseUuid(targetText, "targetNodeId");
        UUID existingRelationId = row.get(USE_RELATION_ID);
        if (existingRelationId != null) {
            try {
                ManagedNodeRelations.RelationView existing = nodeRelations.get(existingRelationId);
                if (DeviceCodes.STATUS_ACTIVE.equals(existing.status())
                        && sourceNodeUuid.equals(existing.sourceNodeId())
                        && targetNodeUuid.equals(existing.targetNodeId())
                        && DeviceCodes.RELATION_USES.equals(existing.relationType())) {
                    return mapBinding(row);
                }
            } catch (ResponseStatusException ignored) {
            }
        }
        ManagedNodeRelations.RelationView created =
                nodeRelations.materializePlatformOnly(
                        new ManagedNodeRelations.CreateRequest(
                                sourceNodeUuid,
                                DeviceCodes.RELATION_USES,
                                targetNodeUuid,
                                nodeRelations.platformNodeId(),
                                null,
                                null,
                                objectMapper.createObjectNode()));
        int updated =
                dsl.update(USE)
                        .set(USE_RELATION_ID, created.id())
                        .set(USE_REVISION, expectedRevision + 1)
                        .set(USE_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_DEVICE_ID.eq(device))
                                        .and(USE_STATUS.eq(DeviceCodes.STATUS_ACTIVE))
                                        .and(USE_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Binding revision conflict");
        return bindingOf(scope, device, owner);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScopeBinding> listActiveBindingsByScope(String scopeRef) {
        String scope = requireScopeRef(scopeRef);
        return dsl.selectFrom(USE)
                .where(USE_SCOPE_REF.eq(scope).and(USE_STATUS.eq(DeviceCodes.STATUS_ACTIVE)))
                .orderBy(USE_OWNER_APP_CODE.asc(), USE_DEVICE_ID.asc())
                .fetch(this::mapBinding);
    }

    @Override
    @Transactional
    public Device recordHeartbeat(
            String deviceId, String ownerAppCode, String presence, OffsetDateTime seenAt) {
        String id = DeviceCommandStore.requireDeviceId(deviceId);
        String owner = DeviceCommandStore.requireOwnerApp(ownerAppCode);
        String presenceCode =
                requirePresence(
                        presence == null || presence.isBlank()
                                ? DeviceCodes.PRESENCE_ONLINE
                                : presence);
        OffsetDateTime seen = seenAt == null ? OffsetDateTime.now() : seenAt;
        int updated =
                dsl.update(DEVICE)
                        .set(PRESENCE, presenceCode)
                        .set(LAST_SEEN_AT, seen)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP_CODE
                                        .eq(owner)
                                        .and(DEVICE_ID_COL.eq(id))
                                        .and(STATUS.eq(DeviceCodes.STATUS_ACTIVE)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "device not found or inactive");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Command appendAcceptedCommand(
            String commandId,
            String deviceId,
            String ownerAppCode,
            String commandType,
            String payloadJson) {
        return commands.appendAcceptedCommand(
                commandId, deviceId, ownerAppCode, commandType, payloadJson);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Command> findCommand(String commandId, String ownerAppCode) {
        return commands.findCommand(commandId, ownerAppCode);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Command> listAcceptedCommands(String deviceId, String ownerAppCode, int limit) {
        return commands.listAcceptedCommands(deviceId, ownerAppCode, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Command> listAcceptedCommands(int limit) {
        return commands.listAcceptedCommands(limit);
    }

    @Override
    @Transactional
    public Command markCommandDispatched(
            String commandId, String ownerAppCode, long expectedRevision) {
        return commands.markCommandDispatched(commandId, ownerAppCode, expectedRevision);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Command> listDispatchedOlderThan(OffsetDateTime updatedBefore, int limit) {
        return commands.listDispatchedOlderThan(updatedBefore, limit);
    }

    @Override
    @Transactional
    public Command markCommandCompleted(
            String commandId, String ownerAppCode, long expectedRevision, String resultJson) {
        return commands.markCommandCompleted(commandId, ownerAppCode, expectedRevision, resultJson);
    }

    @Override
    @Transactional
    public Command markCommandFailed(
            String commandId, String ownerAppCode, long expectedRevision, String resultJson) {
        return commands.markCommandFailed(commandId, ownerAppCode, expectedRevision, resultJson);
    }

    private Device requireActiveForUpdate(String id, String owner, long expectedRevision) {
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        Record row =
                dsl.selectFrom(DEVICE)
                        .where(OWNER_APP_CODE.eq(owner).and(DEVICE_ID_COL.eq(id)))
                        .forUpdate()
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found");
        if (!DeviceCodes.STATUS_ACTIVE.equals(row.get(STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device is not active");
        if (row.get(REVISION) == null || row.get(REVISION) != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device revision conflict");
        return mapDevice(row);
    }

    private ScopeBinding bindingOf(String scope, String device, String owner) {
        Record row =
                dsl.selectFrom(USE)
                        .where(
                                USE_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(USE_SCOPE_REF.eq(scope))
                                        .and(USE_DEVICE_ID.eq(device)))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Binding not found");
        return mapBinding(row);
    }

    private Device mapDevice(Record row) {
        return new Device(
                row.get(DEVICE_ID_COL),
                row.get(DISPLAY_NAME),
                row.get(DEVICE_KIND),
                row.get(EXTERNAL_REF),
                row.get(CREDENTIAL_SECRET_REF),
                row.get(OWNER_APP_CODE),
                row.get(FRAMEWORK_NODE_ID),
                row.get(STATUS),
                row.get(PRESENCE),
                row.get(LAST_SEEN_AT),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private ScopeBinding mapBinding(Record row) {
        UUID relationId = row.get(USE_RELATION_ID);
        return new ScopeBinding(
                row.get(USE_SCOPE_REF),
                row.get(USE_DEVICE_ID),
                row.get(USE_OWNER_APP_CODE),
                row.get(USE_SOURCE_NODE_ID),
                row.get(USE_TARGET_NODE_ID),
                relationId == null ? null : relationId.toString(),
                row.get(USE_STATUS),
                row.get(USE_REVISION),
                row.get(USE_CREATED_AT),
                row.get(USE_UPDATED_AT));
    }

    private static String requireDisplayName(String value) {
        if (value == null || value.isBlank() || value.trim().length() > 200)
            throw new IllegalArgumentException("displayName is required");
        return value.trim();
    }

    private static String requireKind(String value) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("deviceKind is required");
        String kind = value.trim().toUpperCase(java.util.Locale.ROOT);
        if (!DeviceCodes.KINDS.contains(kind))
            throw new IllegalArgumentException(
                    "deviceKind must be TERMINAL|PRINTER|SCANNER|GATEWAY|OTHER");
        return kind;
    }

    private static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound()) return DeviceCommandStore.requireOwnerApp(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank()) return null;
        return ownerAppCode.trim();
    }

    private static String requireScopeRef(String value) {
        if (value == null || value.isBlank() || !SCOPE_REF.matcher(value.trim()).matches())
            throw new IllegalArgumentException("scopeRef is invalid");
        return value.trim();
    }

    private static String requireNodeId(String value) {
        if (value == null || value.isBlank() || value.trim().length() > 64)
            throw new IllegalArgumentException("frameworkNodeId is required");
        return value.trim();
    }

    private static String requireProjectedNodeId(String value, String field) {
        if (value == null || value.isBlank() || value.trim().length() > 64)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required");
        return value.trim();
    }

    private static UUID parseUuid(String value, String field) {
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must be a UUID");
        }
    }

    private static String requirePresence(String value) {
        String presence = value.trim().toUpperCase(java.util.Locale.ROOT);
        if (!DeviceCodes.PRESENCES.contains(presence))
            throw new IllegalArgumentException("presence must be UNKNOWN|ONLINE|OFFLINE");
        return presence;
    }

    private final DeviceCommandStore commands;
}
