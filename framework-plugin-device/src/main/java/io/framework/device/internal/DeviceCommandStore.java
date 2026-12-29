package io.framework.device.internal;

import static io.framework.device.internal.DeviceTables.DEVICE;
import static io.framework.device.internal.DeviceTables.DEVICE_ID_COL;
import static io.framework.device.internal.DeviceTables.OWNER_APP_CODE;
import static io.framework.device.internal.DeviceTables.STATUS;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.app.AppScope;
import io.framework.api.device.DeviceAccess.Command;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Owns the device command ledger. Called inside the registry transaction; every command lookup and
 * transition retains its owner and revision predicates.
 */
final class DeviceCommandStore {

    DeviceCommandStore(DSLContext dsl) {
        this.dsl = dsl;
    }

    static final Pattern DEVICE_ID = Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    static final Pattern COMMAND_ID = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");

    static final Pattern COMMAND_TYPE = Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");

    static final Table<?> COMMAND = DSL.table(DSL.name("fw_plugin_device_command"));

    static final Field<String> COMMAND_ID_COL = DSL.field(DSL.name("command_id"), String.class);

    static final Field<String> COMMAND_DEVICE_ID = DSL.field(DSL.name("device_id"), String.class);

    static final Field<String> COMMAND_OWNER_APP_CODE =
            DSL.field(DSL.name("owner_app_code"), String.class);

    static final Field<String> COMMAND_TYPE_COL = DSL.field(DSL.name("command_type"), String.class);

    static final Field<JSONB> PAYLOAD_JSON = DSL.field(DSL.name("payload_json"), JSONB.class);

    static final Field<JSONB> RESULT_JSON = DSL.field(DSL.name("result_json"), JSONB.class);

    static final Field<String> COMMAND_STATUS = DSL.field(DSL.name("status"), String.class);

    static final Field<Long> COMMAND_REVISION = DSL.field(DSL.name("revision"), Long.class);

    static final Field<OffsetDateTime> COMMAND_CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);

    static final Field<OffsetDateTime> COMMAND_UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private final DSLContext dsl;

    Command appendAcceptedCommand(
            String commandId,
            String deviceId,
            String ownerAppCode,
            String commandType,
            String payloadJson) {
        String cid = requireCommandId(commandId);
        String device = requireDeviceId(deviceId);
        String owner = requireOwnerApp(ownerAppCode);
        if (!dsl.fetchExists(
                dsl.selectOne()
                        .from(DEVICE)
                        .where(
                                DEVICE_ID_COL
                                        .eq(device)
                                        .and(OWNER_APP_CODE.eq(owner))
                                        .and(STATUS.eq(DeviceCodes.STATUS_ACTIVE)))))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "deviceId not found or inactive");
        String type = requireCommandType(commandType);
        String payload = requireJsonObject(payloadJson, "payloadJson");
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(COMMAND)
                        .where(COMMAND_OWNER_APP_CODE.eq(owner).and(COMMAND_ID_COL.eq(cid)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Command already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(COMMAND)
                .set(COMMAND_ID_COL, cid)
                .set(COMMAND_DEVICE_ID, device)
                .set(COMMAND_OWNER_APP_CODE, owner)
                .set(COMMAND_TYPE_COL, type)
                .set(PAYLOAD_JSON, JSONB.valueOf(payload))
                .setNull(RESULT_JSON)
                .set(COMMAND_STATUS, DeviceCodes.COMMAND_ACCEPTED)
                .set(COMMAND_REVISION, 1L)
                .set(COMMAND_CREATED_AT, now)
                .set(COMMAND_UPDATED_AT, now)
                .execute();
        return findCommand(cid, owner).orElseThrow();
    }

    Optional<Command> findCommand(String commandId, String ownerAppCode) {
        String cid = requireCommandId(commandId);
        String owner = requireOwnerApp(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(COMMAND)
                                .where(COMMAND_OWNER_APP_CODE.eq(owner).and(COMMAND_ID_COL.eq(cid)))
                                .fetchOne())
                .map(this::mapCommand);
    }

    List<Command> listAcceptedCommands(String deviceId, String ownerAppCode, int limit) {
        String device = requireDeviceId(deviceId);
        String owner = requireOwnerApp(ownerAppCode);
        int capped = limit < 1 ? 50 : Math.min(limit, 200);
        return dsl.selectFrom(COMMAND)
                .where(
                        COMMAND_OWNER_APP_CODE
                                .eq(owner)
                                .and(COMMAND_DEVICE_ID.eq(device))
                                .and(COMMAND_STATUS.eq(DeviceCodes.COMMAND_ACCEPTED)))
                .orderBy(COMMAND_CREATED_AT.asc())
                .limit(capped)
                .fetch(this::mapCommand);
    }

    List<Command> listAcceptedCommands(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(COMMAND)
                .where(COMMAND_STATUS.eq(DeviceCodes.COMMAND_ACCEPTED))
                .orderBy(COMMAND_CREATED_AT.asc())
                .limit(limit)
                .fetch(this::mapCommand);
    }

    Command markCommandDispatched(String commandId, String ownerAppCode, long expectedRevision) {
        return transitionCommand(
                commandId,
                ownerAppCode,
                expectedRevision,
                DeviceCodes.COMMAND_DISPATCHED,
                null,
                Set.of(DeviceCodes.COMMAND_ACCEPTED));
    }

    List<Command> listDispatchedOlderThan(OffsetDateTime updatedBefore, int limit) {
        if (updatedBefore == null) throw new IllegalArgumentException("updatedBefore is required");
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(COMMAND)
                .where(
                        COMMAND_STATUS
                                .eq(DeviceCodes.COMMAND_DISPATCHED)
                                .and(COMMAND_UPDATED_AT.lt(updatedBefore)))
                .orderBy(COMMAND_UPDATED_AT.asc())
                .limit(limit)
                .fetch(this::mapCommand);
    }

    Command markCommandCompleted(
            String commandId, String ownerAppCode, long expectedRevision, String resultJson) {
        return transitionCommand(
                commandId,
                ownerAppCode,
                expectedRevision,
                DeviceCodes.COMMAND_COMPLETED,
                resultJson,
                Set.of(DeviceCodes.COMMAND_ACCEPTED, DeviceCodes.COMMAND_DISPATCHED));
    }

    Command markCommandFailed(
            String commandId, String ownerAppCode, long expectedRevision, String resultJson) {
        return transitionCommand(
                commandId,
                ownerAppCode,
                expectedRevision,
                DeviceCodes.COMMAND_FAILED,
                resultJson,
                Set.of(DeviceCodes.COMMAND_ACCEPTED, DeviceCodes.COMMAND_DISPATCHED));
    }

    Command transitionCommand(
            String commandId,
            String ownerAppCode,
            long expectedRevision,
            String toStatus,
            String resultJson,
            Set<String> fromStatuses) {
        String cid = requireCommandId(commandId);
        String owner = requireOwnerApp(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String result =
                resultJson == null || resultJson.isBlank()
                        ? null
                        : requireJsonObject(resultJson, "resultJson");
        var update =
                dsl.update(COMMAND)
                        .set(COMMAND_STATUS, toStatus)
                        .set(COMMAND_REVISION, expectedRevision + 1)
                        .set(COMMAND_UPDATED_AT, currentOffsetDateTime());
        if (result != null) update = update.set(RESULT_JSON, JSONB.valueOf(result));
        int updated =
                update.where(
                                COMMAND_OWNER_APP_CODE
                                        .eq(owner)
                                        .and(COMMAND_ID_COL.eq(cid))
                                        .and(COMMAND_STATUS.in(fromStatuses))
                                        .and(COMMAND_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Command revision conflict");
        return findCommand(cid, owner).orElseThrow();
    }

    Command mapCommand(Record row) {
        JSONB payload = row.get(PAYLOAD_JSON);
        JSONB result = row.get(RESULT_JSON);
        return new Command(
                row.get(COMMAND_ID_COL),
                row.get(COMMAND_DEVICE_ID),
                row.get(COMMAND_OWNER_APP_CODE),
                row.get(COMMAND_TYPE_COL),
                payload == null ? "{}" : payload.data(),
                result == null ? null : result.data(),
                row.get(COMMAND_STATUS),
                row.get(COMMAND_REVISION),
                row.get(COMMAND_CREATED_AT),
                row.get(COMMAND_UPDATED_AT));
    }

    static String requireDeviceId(String value) {
        if (value == null || value.isBlank() || !DEVICE_ID.matcher(value.trim()).matches())
            throw new IllegalArgumentException("deviceId is invalid");
        return value.trim();
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定须显式 owner。 */
    static String requireOwnerApp(String value) {
        try {
            return AppScope.resolveOwnerAppCode(value);
        } catch (AppScope.AppScopeRequiredException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        } catch (AppScope.AppScopeMismatchException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    static String requireCommandId(String value) {
        if (value == null || value.isBlank() || !COMMAND_ID.matcher(value.trim()).matches())
            throw new IllegalArgumentException("commandId is invalid");
        return value.trim();
    }

    static String requireCommandType(String value) {
        if (value == null || value.isBlank() || !COMMAND_TYPE.matcher(value.trim()).matches())
            throw new IllegalArgumentException("commandType is invalid");
        return value.trim();
    }

    static String requireJsonObject(String value, String field) {
        String json = value == null || value.isBlank() ? "{}" : value.trim();
        if (!json.startsWith("{") || !json.endsWith("}"))
            throw new IllegalArgumentException(field + " must be a JSON object");
        return json;
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
