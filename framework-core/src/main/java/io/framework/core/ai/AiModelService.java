package io.framework.core.ai;

import io.framework.api.ai.AiModelAccess;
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
 * AI 模型、调用受理与 LOCAL 完成 Host 薄存储（ADR-0050/0056/0063/0082）。
 */
@Service
public class AiModelService implements AiModelAccess {
    private static final Pattern MODEL_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private static final Table<?> MODEL = DSL.table(DSL.name("fw_plugin_ai_model"));
    private static final Field<String> MODEL_ID_COL = DSL.field(DSL.name("model_id"), String.class);
    private static final Field<String> DISPLAY_NAME = DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> PROVIDER_REF = DSL.field(DSL.name("provider_ref"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> INVOCATION = DSL.table(DSL.name("fw_plugin_ai_invocation"));
    private static final Field<String> INVOCATION_ID = DSL.field(DSL.name("invocation_id"), String.class);
    private static final Field<JSONB> INPUT_JSON = DSL.field(DSL.name("input_json"), JSONB.class);

    private final DSLContext dsl;

    public AiModelService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Model create(String modelId, String displayName, String providerRef) {
        String id = requireId(modelId);
        String name = requireDisplayName(displayName);
        String provider = requireProviderRef(providerRef);
        if (dsl.fetchExists(dsl.selectOne().from(MODEL).where(MODEL_ID_COL.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Model already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(MODEL)
            .set(MODEL_ID_COL, id)
            .set(DISPLAY_NAME, name)
            .set(PROVIDER_REF, provider)
            .set(STATUS, AiCodes.STATUS_ACTIVE)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Model update(String modelId, String displayName, String providerRef, long expectedRevision) {
        String id = requireId(modelId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String name = requireDisplayName(displayName);
        String provider = requireProviderRef(providerRef);
        int updated = dsl.update(MODEL)
            .set(DISPLAY_NAME, name)
            .set(PROVIDER_REF, provider)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(MODEL_ID_COL.eq(id)
                .and(STATUS.eq(AiCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Model revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Model disable(String modelId, long expectedRevision) {
        String id = requireId(modelId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(MODEL)
            .set(STATUS, AiCodes.STATUS_DISABLED)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(MODEL_ID_COL.eq(id)
                .and(STATUS.eq(AiCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Model revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Model> listActive() {
        return dsl.selectFrom(MODEL)
            .where(STATUS.eq(AiCodes.STATUS_ACTIVE))
            .orderBy(MODEL_ID_COL.asc())
            .fetch(this::mapModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Model> find(String modelId) {
        String id = requireId(modelId);
        return Optional.ofNullable(dsl.selectFrom(MODEL).where(MODEL_ID_COL.eq(id)).fetchOne())
            .map(this::mapModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Model> findActive(String modelId) {
        return find(modelId).filter(model -> AiCodes.STATUS_ACTIVE.equals(model.status()));
    }

    @Override
    @Transactional
    public Invocation appendAccepted(String invocationId, String modelId, String inputJson) {
        String iid = requireInvocationId(invocationId);
        String model = requireId(modelId);
        if (findActive(model).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "modelId not found or inactive");
        String input = requireInput(inputJson);
        if (dsl.fetchExists(dsl.selectOne().from(INVOCATION).where(INVOCATION_ID.eq(iid))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invocation already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(INVOCATION)
            .set(INVOCATION_ID, iid)
            .set(MODEL_ID_COL, model)
            .set(INPUT_JSON, JSONB.valueOf(input))
            .set(STATUS, AiCodes.INVOCATION_ACCEPTED)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return findInvocation(iid).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Invocation> findInvocation(String invocationId) {
        String iid = requireInvocationId(invocationId);
        return Optional.ofNullable(dsl.selectFrom(INVOCATION).where(INVOCATION_ID.eq(iid)).fetchOne())
            .map(this::mapInvocation);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Invocation> listAccepted(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(INVOCATION)
            .where(STATUS.eq(AiCodes.INVOCATION_ACCEPTED))
            .orderBy(CREATED_AT.asc())
            .limit(limit)
            .fetch(this::mapInvocation);
    }

    @Override
    @Transactional
    public Invocation markCompleted(String invocationId, long expectedRevision) {
        return transitionInvocation(invocationId, expectedRevision,
            AiCodes.INVOCATION_ACCEPTED, AiCodes.INVOCATION_COMPLETED);
    }

    @Override
    @Transactional
    public Invocation markFailed(String invocationId, long expectedRevision) {
        return transitionInvocation(invocationId, expectedRevision,
            AiCodes.INVOCATION_ACCEPTED, AiCodes.INVOCATION_FAILED);
    }

    private Invocation transitionInvocation(
        String invocationId,
        long expectedRevision,
        String fromStatus,
        String toStatus
    ) {
        String iid = requireInvocationId(invocationId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(INVOCATION)
            .set(STATUS, toStatus)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(INVOCATION_ID.eq(iid)
                .and(STATUS.eq(fromStatus))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invocation revision conflict");
        return findInvocation(iid).orElseThrow();
    }

    private Model mapModel(Record row) {
        return new Model(
            row.get(MODEL_ID_COL),
            row.get(DISPLAY_NAME),
            row.get(PROVIDER_REF),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private Invocation mapInvocation(Record row) {
        JSONB input = row.get(INPUT_JSON);
        return new Invocation(
            row.get(INVOCATION_ID),
            row.get(MODEL_ID_COL),
            input == null ? "{}" : input.data(),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private static String requireId(String modelId) {
        if (modelId == null || !MODEL_ID.matcher(modelId).matches())
            throw new IllegalArgumentException("Invalid modelId");
        return modelId;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank() || displayName.length() > 200)
            throw new IllegalArgumentException("displayName is required (max 200)");
        return displayName.trim();
    }

    private static String requireProviderRef(String providerRef) {
        if (providerRef == null || providerRef.isBlank() || providerRef.length() > 200)
            throw new IllegalArgumentException("providerRef is required (max 200)");
        return providerRef.trim();
    }

    private static String requireInvocationId(String invocationId) {
        if (invocationId == null || invocationId.isBlank() || invocationId.length() > 64)
            throw new IllegalArgumentException("invocationId is required (max 64)");
        return invocationId.trim();
    }

    private static String requireInput(String inputJson) {
        if (inputJson == null || inputJson.isBlank())
            return "{}";
        if (inputJson.length() > 1_048_576)
            throw new IllegalArgumentException("inputJson exceeds 1MiB");
        return inputJson;
    }
}
