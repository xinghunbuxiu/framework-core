package io.framework.core.scheduler;

import io.framework.api.scheduler.SchedulerJobAccess;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 调度任务 Host 薄存储（插件域表，ADR-0036/0043/0076）。
 */
@Service
public class SchedulerJobService implements SchedulerJobAccess {
    private static final Pattern JOB_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private static final Table<?> JOB = DSL.table(DSL.name("fw_plugin_scheduler_job"));
    private static final Field<String> JOB_ID_COL = DSL.field(DSL.name("job_id"), String.class);
    private static final Field<String> DISPLAY_NAME = DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> CRON_EXPRESSION = DSL.field(DSL.name("cron_expression"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<String> FIRE_EVENT_TYPE_ID =
        DSL.field(DSL.name("fire_event_type_id"), String.class);
    private static final Field<JSONB> FIRE_PAYLOAD_JSON =
        DSL.field(DSL.name("fire_payload_json"), JSONB.class);
    private static final Field<OffsetDateTime> LAST_RUN_AT =
        DSL.field(DSL.name("last_run_at"), OffsetDateTime.class);
    private static final Field<String> LAST_RUN_STATUS =
        DSL.field(DSL.name("last_run_status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private final DSLContext dsl;

    public SchedulerJobService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Job create(
        String jobId,
        String displayName,
        String cronExpression,
        String fireEventTypeId,
        String firePayloadJson
    ) {
        String id = requireJobId(jobId);
        String name = requireDisplayName(displayName);
        String cron = requireCron(cronExpression);
        String fireType = normalizeFireEventTypeId(fireEventTypeId);
        String firePayload = normalizeFirePayload(fireType, firePayloadJson);
        if (dsl.fetchExists(dsl.selectOne().from(JOB).where(JOB_ID_COL.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job already exists");
        OffsetDateTime now = OffsetDateTime.now();
        var insert = dsl.insertInto(JOB)
            .set(JOB_ID_COL, id)
            .set(DISPLAY_NAME, name)
            .set(CRON_EXPRESSION, cron)
            .set(STATUS, SchedulerCodes.STATUS_ACTIVE)
            .setNull(LAST_RUN_AT)
            .setNull(LAST_RUN_STATUS)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now);
        if (fireType == null) {
            insert.setNull(FIRE_EVENT_TYPE_ID).setNull(FIRE_PAYLOAD_JSON);
        } else {
            insert.set(FIRE_EVENT_TYPE_ID, fireType)
                .set(FIRE_PAYLOAD_JSON, JSONB.valueOf(firePayload));
        }
        insert.execute();
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Job update(
        String jobId,
        String displayName,
        String cronExpression,
        String fireEventTypeId,
        String firePayloadJson,
        long expectedRevision
    ) {
        String id = requireJobId(jobId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String name = requireDisplayName(displayName);
        String cron = requireCron(cronExpression);
        String fireType = normalizeFireEventTypeId(fireEventTypeId);
        String firePayload = normalizeFirePayload(fireType, firePayloadJson);
        var update = dsl.update(JOB)
            .set(DISPLAY_NAME, name)
            .set(CRON_EXPRESSION, cron)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime());
        if (fireType == null) {
            update.setNull(FIRE_EVENT_TYPE_ID).setNull(FIRE_PAYLOAD_JSON);
        } else {
            update.set(FIRE_EVENT_TYPE_ID, fireType)
                .set(FIRE_PAYLOAD_JSON, JSONB.valueOf(firePayload));
        }
        int updated = update
            .where(JOB_ID_COL.eq(id)
                .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Job disable(String jobId, long expectedRevision) {
        String id = requireJobId(jobId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(JOB)
            .set(STATUS, SchedulerCodes.STATUS_DISABLED)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(JOB_ID_COL.eq(id)
                .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Job> listActive() {
        return dsl.selectFrom(JOB)
            .where(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
            .orderBy(JOB_ID_COL.asc())
            .fetch(this::map);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Job> find(String jobId) {
        String id = requireJobId(jobId);
        return Optional.ofNullable(dsl.selectFrom(JOB).where(JOB_ID_COL.eq(id)).fetchOne())
            .map(this::map);
    }

    @Override
    @Transactional
    public Job recordRun(String jobId, long expectedRevision, OffsetDateTime ranAt, String runStatus) {
        String id = requireJobId(jobId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (ranAt == null)
            throw new IllegalArgumentException("ranAt is required");
        if (!SchedulerCodes.RUN_OK.equals(runStatus) && !SchedulerCodes.RUN_FAILED.equals(runStatus))
            throw new IllegalArgumentException("runStatus must be OK or FAILED");
        int updated = dsl.update(JOB)
            .set(LAST_RUN_AT, ranAt)
            .set(LAST_RUN_STATUS, runStatus)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(JOB_ID_COL.eq(id)
                .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job revision conflict");
        return find(id).orElseThrow();
    }

    private Job map(Record row) {
        JSONB payload = row.get(FIRE_PAYLOAD_JSON);
        return new Job(
            row.get(JOB_ID_COL),
            row.get(DISPLAY_NAME),
            row.get(CRON_EXPRESSION),
            row.get(STATUS),
            row.get(FIRE_EVENT_TYPE_ID),
            payload == null ? null : payload.data(),
            row.get(LAST_RUN_AT),
            row.get(LAST_RUN_STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private static String requireJobId(String jobId) {
        if (jobId == null || !JOB_ID.matcher(jobId).matches())
            throw new IllegalArgumentException("Invalid jobId");
        return jobId;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank() || displayName.length() > 200)
            throw new IllegalArgumentException("displayName is required (max 200)");
        return displayName.trim();
    }

    private static String requireCron(String cronExpression) {
        if (cronExpression == null || cronExpression.isBlank() || cronExpression.length() > 120)
            throw new IllegalArgumentException("cronExpression is required (max 120)");
        String cron = cronExpression.trim();
        try {
            CronExpression.parse(cron);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid cronExpression", exception);
        }
        return cron;
    }

    private static String normalizeFireEventTypeId(String fireEventTypeId) {
        if (fireEventTypeId == null || fireEventTypeId.isBlank())
            return null;
        String trimmed = fireEventTypeId.trim();
        if (trimmed.length() > 200)
            throw new IllegalArgumentException("fireEventTypeId max 200");
        return trimmed;
    }

    private static String normalizeFirePayload(String fireEventTypeId, String firePayloadJson) {
        if (fireEventTypeId == null) {
            if (firePayloadJson != null && !firePayloadJson.isBlank())
                throw new IllegalArgumentException("firePayloadJson requires fireEventTypeId");
            return null;
        }
        if (firePayloadJson == null || firePayloadJson.isBlank())
            return "{}";
        if (firePayloadJson.length() > 1_048_576)
            throw new IllegalArgumentException("firePayloadJson exceeds 1MiB");
        return firePayloadJson;
    }
}
