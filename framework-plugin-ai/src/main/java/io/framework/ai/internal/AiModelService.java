package io.framework.ai.internal;

import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.ai.AiModelAccess;
import io.framework.api.app.AppScope;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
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

/** AI 模型、调用受理与 Provider 完成 Host 薄存储（ADR-0050/0056/0063/0082/0136/0167）。 */
@Service
public class AiModelService implements AiModelAccess {
    private static final Pattern MODEL_ID =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private static final Table<?> MODEL = DSL.table(DSL.name("fw_plugin_ai_model"));
    private static final Field<String> MODEL_ID_COL = DSL.field(DSL.name("model_id"), String.class);
    private static final Field<String> DISPLAY_NAME =
            DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> PROVIDER_REF =
            DSL.field(DSL.name("provider_ref"), String.class);
    private static final Field<String> OWNER_APP =
            DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> INVOCATION = DSL.table(DSL.name("fw_plugin_ai_invocation"));
    private static final Field<String> INVOCATION_ID =
            DSL.field(DSL.name("invocation_id"), String.class);
    private static final Field<JSONB> INPUT_JSON = DSL.field(DSL.name("input_json"), JSONB.class);
    private static final Field<JSONB> OUTPUT_JSON = DSL.field(DSL.name("output_json"), JSONB.class);
    private static final Field<String> LAST_ERROR = DSL.field(DSL.name("last_error"), String.class);

    private final DSLContext dsl;

    public AiModelService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Model create(
            String modelId, String displayName, String providerRef, String ownerAppCode) {
        String id = requireId(modelId);
        String name = requireDisplayName(displayName);
        String provider = requireProviderRef(providerRef);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (dsl.fetchExists(
                dsl.selectOne().from(MODEL).where(OWNER_APP.eq(owner).and(MODEL_ID_COL.eq(id)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Model already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(MODEL)
                .set(MODEL_ID_COL, id)
                .set(DISPLAY_NAME, name)
                .set(PROVIDER_REF, provider)
                .set(OWNER_APP, owner)
                .set(STATUS, AiCodes.STATUS_ACTIVE)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Model update(
            String modelId,
            String displayName,
            String providerRef,
            long expectedRevision,
            String ownerAppCode) {
        String id = requireId(modelId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        requireActiveModelForUpdate(id, owner, expectedRevision);
        String name = requireDisplayName(displayName);
        String provider = requireProviderRef(providerRef);
        int updated =
                dsl.update(MODEL)
                        .set(DISPLAY_NAME, name)
                        .set(PROVIDER_REF, provider)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(MODEL_ID_COL.eq(id))
                                        .and(STATUS.eq(AiCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Model revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Model disable(String modelId, long expectedRevision, String ownerAppCode) {
        String id = requireId(modelId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        requireActiveModelForUpdate(id, owner, expectedRevision);
        int updated =
                dsl.update(MODEL)
                        .set(STATUS, AiCodes.STATUS_DISABLED)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(MODEL_ID_COL.eq(id))
                                        .and(STATUS.eq(AiCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Model revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Model> listActive() {
        return listActive(null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Model> listActive(String ownerAppCode) {
        var condition = STATUS.eq(AiCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(OWNER_APP.eq(ownerFilter));
        return dsl.selectFrom(MODEL)
                .where(condition)
                .orderBy(OWNER_APP.asc(), MODEL_ID_COL.asc())
                .fetch(this::mapModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Model> find(String modelId, String ownerAppCode) {
        String id = requireId(modelId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(MODEL)
                                .where(OWNER_APP.eq(owner).and(MODEL_ID_COL.eq(id)))
                                .fetchOne())
                .map(this::mapModel);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Model> findActive(String modelId, String ownerAppCode) {
        return find(modelId, ownerAppCode)
                .filter(model -> AiCodes.STATUS_ACTIVE.equals(model.status()));
    }

    @Override
    @Transactional
    public Invocation appendAccepted(
            String invocationId, String modelId, String ownerAppCode, String inputJson) {
        String iid = requireInvocationId(invocationId);
        String model = requireId(modelId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (findActive(model, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "modelId not found or inactive");
        String input = requireInput(inputJson);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(INVOCATION)
                        .where(OWNER_APP.eq(owner).and(INVOCATION_ID.eq(iid)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invocation already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(INVOCATION)
                .set(INVOCATION_ID, iid)
                .set(MODEL_ID_COL, model)
                .set(OWNER_APP, owner)
                .set(INPUT_JSON, JSONB.valueOf(input))
                .setNull(OUTPUT_JSON)
                .setNull(LAST_ERROR)
                .set(STATUS, AiCodes.INVOCATION_ACCEPTED)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findInvocation(iid, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Invocation> findInvocation(String invocationId, String ownerAppCode) {
        String iid = requireInvocationId(invocationId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(INVOCATION)
                                .where(OWNER_APP.eq(owner).and(INVOCATION_ID.eq(iid)))
                                .fetchOne())
                .map(this::mapInvocation);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Invocation> listAccepted(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(INVOCATION)
                .where(STATUS.eq(AiCodes.INVOCATION_ACCEPTED))
                .orderBy(CREATED_AT.asc())
                .limit(limit)
                .fetch(this::mapInvocation);
    }

    @Override
    @Transactional
    public Invocation markCompleted(
            String invocationId, String ownerAppCode, long expectedRevision, String outputJson) {
        String iid = requireInvocationId(invocationId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String output = requireInput(outputJson);
        int updated =
                dsl.update(INVOCATION)
                        .set(STATUS, AiCodes.INVOCATION_COMPLETED)
                        .set(OUTPUT_JSON, JSONB.valueOf(output))
                        .setNull(LAST_ERROR)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(INVOCATION_ID.eq(iid))
                                        .and(STATUS.eq(AiCodes.INVOCATION_ACCEPTED))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invocation revision conflict");
        return findInvocation(iid, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Invocation markFailed(
            String invocationId, String ownerAppCode, long expectedRevision, String error) {
        String iid = requireInvocationId(invocationId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String detail = truncateError(error);
        int updated =
                dsl.update(INVOCATION)
                        .set(STATUS, AiCodes.INVOCATION_FAILED)
                        .set(LAST_ERROR, detail)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(INVOCATION_ID.eq(iid))
                                        .and(STATUS.eq(AiCodes.INVOCATION_ACCEPTED))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Invocation revision conflict");
        return findInvocation(iid, owner).orElseThrow();
    }

    private void requireActiveModelForUpdate(String id, String owner, long expectedRevision) {
        Model current =
                find(id, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Model not found"));
        if (!AiCodes.STATUS_ACTIVE.equals(current.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Model is not active");
        if (current.revision() != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Model revision conflict");
    }

    private Model mapModel(Record row) {
        return new Model(
                row.get(MODEL_ID_COL),
                row.get(DISPLAY_NAME),
                row.get(PROVIDER_REF),
                row.get(OWNER_APP),
                row.get(STATUS),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private Invocation mapInvocation(Record row) {
        JSONB input = row.get(INPUT_JSON);
        JSONB output = row.get(OUTPUT_JSON);
        return new Invocation(
                row.get(INVOCATION_ID),
                row.get(MODEL_ID_COL),
                row.get(OWNER_APP),
                input == null ? "{}" : input.data(),
                row.get(STATUS),
                output == null ? null : output.data(),
                row.get(LAST_ERROR),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private static String requireId(String modelId) {
        if (modelId == null || !MODEL_ID.matcher(modelId).matches())
            throw new IllegalArgumentException("Invalid modelId");
        return modelId;
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定须显式 owner。 */
    private static String requireOwnerAppCode(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        } catch (AppScope.AppScopeMismatchException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    private static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound()) return requireOwnerAppCode(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank()) return null;
        return ownerAppCode.trim();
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
        if (inputJson == null || inputJson.isBlank()) return "{}";
        if (inputJson.length() > 1_048_576)
            throw new IllegalArgumentException("inputJson exceeds 1MiB");
        return inputJson;
    }

    private static String truncateError(String error) {
        if (error == null || error.isBlank()) return "unknown";
        String trimmed = error.trim();
        return trimmed.length() <= 1000 ? trimmed : trimmed.substring(0, 1000);
    }
}
