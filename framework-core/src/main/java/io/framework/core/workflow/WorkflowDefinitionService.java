package io.framework.core.workflow;

import io.framework.api.workflow.WorkflowDefinitionAccess;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 工作流定义、启动受理与 LOCAL 完成 Host 薄存储（ADR-0047/0053/0060/0079）。
 */
@Service
public class WorkflowDefinitionService implements WorkflowDefinitionAccess {
    private static final Pattern DEFINITION_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private static final Table<?> DEFINITION = DSL.table(DSL.name("fw_plugin_workflow_definition"));
    private static final Field<String> DEFINITION_ID_COL =
        DSL.field(DSL.name("definition_id"), String.class);
    private static final Field<String> DISPLAY_NAME = DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> INSTANCE = DSL.table(DSL.name("fw_plugin_workflow_instance"));
    private static final Field<String> INSTANCE_ID = DSL.field(DSL.name("instance_id"), String.class);
    private static final Field<String> BUSINESS_KEY = DSL.field(DSL.name("business_key"), String.class);
    private static final Field<JSONB> INPUT_JSON = DSL.field(DSL.name("input_json"), JSONB.class);

    private final DSLContext dsl;

    public WorkflowDefinitionService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Definition create(String definitionId, String displayName) {
        String id = requireId(definitionId);
        String name = requireDisplayName(displayName);
        if (dsl.fetchExists(dsl.selectOne().from(DEFINITION).where(DEFINITION_ID_COL.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Definition already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(DEFINITION)
            .set(DEFINITION_ID_COL, id)
            .set(DISPLAY_NAME, name)
            .set(STATUS, WorkflowCodes.STATUS_ACTIVE)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Definition update(String definitionId, String displayName, long expectedRevision) {
        String id = requireId(definitionId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String name = requireDisplayName(displayName);
        int updated = dsl.update(DEFINITION)
            .set(DISPLAY_NAME, name)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(DEFINITION_ID_COL.eq(id)
                .and(STATUS.eq(WorkflowCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Definition revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Definition disable(String definitionId, long expectedRevision) {
        String id = requireId(definitionId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(DEFINITION)
            .set(STATUS, WorkflowCodes.STATUS_DISABLED)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(DEFINITION_ID_COL.eq(id)
                .and(STATUS.eq(WorkflowCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Definition revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Definition> listActive() {
        return dsl.selectFrom(DEFINITION)
            .where(STATUS.eq(WorkflowCodes.STATUS_ACTIVE))
            .orderBy(DEFINITION_ID_COL.asc())
            .fetch(this::mapDefinition);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Definition> find(String definitionId) {
        String id = requireId(definitionId);
        return Optional.ofNullable(
                dsl.selectFrom(DEFINITION).where(DEFINITION_ID_COL.eq(id)).fetchOne())
            .map(this::mapDefinition);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Definition> findActive(String definitionId) {
        return find(definitionId).filter(definition -> WorkflowCodes.STATUS_ACTIVE.equals(definition.status()));
    }

    @Override
    @Transactional
    public Instance appendAccepted(
        String instanceId,
        String definitionId,
        String businessKey,
        String inputJson
    ) {
        String iid = requireInstanceId(instanceId);
        String definition = requireId(definitionId);
        if (findActive(definition).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "definitionId not found or inactive");
        String key = optionalBusinessKey(businessKey);
        String input = requireInput(inputJson);
        if (dsl.fetchExists(dsl.selectOne().from(INSTANCE).where(INSTANCE_ID.eq(iid))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Instance already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(INSTANCE)
            .set(INSTANCE_ID, iid)
            .set(DEFINITION_ID_COL, definition)
            .set(BUSINESS_KEY, key)
            .set(INPUT_JSON, JSONB.valueOf(input))
            .set(STATUS, WorkflowCodes.INSTANCE_ACCEPTED)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return findInstance(iid).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instance> findInstance(String instanceId) {
        String iid = requireInstanceId(instanceId);
        return Optional.ofNullable(dsl.selectFrom(INSTANCE).where(INSTANCE_ID.eq(iid)).fetchOne())
            .map(this::mapInstance);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Instance> listAccepted(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(INSTANCE)
            .where(STATUS.eq(WorkflowCodes.INSTANCE_ACCEPTED))
            .orderBy(CREATED_AT.asc())
            .limit(limit)
            .fetch(this::mapInstance);
    }

    @Override
    @Transactional
    public Instance markCompleted(String instanceId, long expectedRevision) {
        return transitionInstance(instanceId, expectedRevision,
            WorkflowCodes.INSTANCE_ACCEPTED, WorkflowCodes.INSTANCE_COMPLETED);
    }

    @Override
    @Transactional
    public Instance markFailed(String instanceId, long expectedRevision) {
        return transitionInstance(instanceId, expectedRevision,
            WorkflowCodes.INSTANCE_ACCEPTED, WorkflowCodes.INSTANCE_FAILED);
    }

    private Instance transitionInstance(
        String instanceId,
        long expectedRevision,
        String fromStatus,
        String toStatus
    ) {
        String iid = requireInstanceId(instanceId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(INSTANCE)
            .set(STATUS, toStatus)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(INSTANCE_ID.eq(iid)
                .and(STATUS.eq(fromStatus))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Instance revision conflict");
        return findInstance(iid).orElseThrow();
    }

    private Definition mapDefinition(Record row) {
        return new Definition(
            row.get(DEFINITION_ID_COL),
            row.get(DISPLAY_NAME),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private Instance mapInstance(Record row) {
        JSONB input = row.get(INPUT_JSON);
        return new Instance(
            row.get(INSTANCE_ID),
            row.get(DEFINITION_ID_COL),
            row.get(BUSINESS_KEY),
            input == null ? "{}" : input.data(),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private static String requireId(String definitionId) {
        if (definitionId == null || !DEFINITION_ID.matcher(definitionId).matches())
            throw new IllegalArgumentException("Invalid definitionId");
        return definitionId;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank() || displayName.length() > 200)
            throw new IllegalArgumentException("displayName is required (max 200)");
        return displayName.trim();
    }

    private static String requireInstanceId(String instanceId) {
        if (instanceId == null || instanceId.isBlank() || instanceId.length() > 64)
            throw new IllegalArgumentException("instanceId is required (max 64)");
        return instanceId.trim();
    }

    private static String optionalBusinessKey(String businessKey) {
        if (businessKey == null || businessKey.isBlank())
            return null;
        String value = businessKey.trim();
        if (value.length() > 200)
            throw new IllegalArgumentException("businessKey max 200");
        return value;
    }

    private static String requireInput(String inputJson) {
        if (inputJson == null || inputJson.isBlank())
            return "{}";
        if (inputJson.length() > 1_048_576)
            throw new IllegalArgumentException("inputJson exceeds 1MiB");
        return inputJson;
    }
}
