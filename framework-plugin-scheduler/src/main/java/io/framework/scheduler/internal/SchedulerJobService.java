package io.framework.scheduler.internal;

import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.app.AppScope;
import io.framework.api.scheduler.SchedulerJobAccess;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 调度任务 Host 薄存储（插件域表，ADR-0036/0043/0076/0131/0147/0167）。 */
@Service
public class SchedulerJobService implements SchedulerJobAccess {
    private static final Pattern JOB_ID =
            Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private static final Table<?> JOB = DSL.table(DSL.name("fw_plugin_scheduler_job"));
    private static final Field<String> JOB_ID_COL = DSL.field(DSL.name("job_id"), String.class);
    private static final Field<String> OWNER_APP =
            DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> DISPLAY_NAME =
            DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> CRON_EXPRESSION =
            DSL.field(DSL.name("cron_expression"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<String> FIRE_EVENT_TYPE_ID =
            DSL.field(DSL.name("fire_event_type_id"), String.class);
    private static final Field<JSONB> FIRE_PAYLOAD_JSON =
            DSL.field(DSL.name("fire_payload_json"), JSONB.class);
    private static final Field<String> FIRE_GATE_ACTION_ID =
            DSL.field(DSL.name("fire_gate_action_id"), String.class);
    private static final Field<JSONB> FIRE_GATE_PAYLOAD_JSON =
            DSL.field(DSL.name("fire_gate_payload_json"), JSONB.class);
    private static final Field<String> TIMEZONE = DSL.field(DSL.name("timezone"), String.class);
    private static final Field<String> MISFIRE_POLICY =
            DSL.field(DSL.name("misfire_policy"), String.class);
    private static final Field<OffsetDateTime> NEXT_RUN_AT =
            DSL.field(DSL.name("next_run_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> LOCKED_UNTIL =
            DSL.field(DSL.name("locked_until"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> LAST_RUN_AT =
            DSL.field(DSL.name("last_run_at"), OffsetDateTime.class);
    private static final Field<String> LAST_RUN_STATUS =
            DSL.field(DSL.name("last_run_status"), String.class);
    private static final Field<Integer> CONSECUTIVE_FAILURES =
            DSL.field(DSL.name("consecutive_failures"), Integer.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> RUN = DSL.table(DSL.name("fw_plugin_scheduler_run"));
    private static final Field<String> RUN_ID = DSL.field(DSL.name("run_id"), String.class);
    private static final Field<String> FIRE_KIND = DSL.field(DSL.name("fire_kind"), String.class);
    private static final Field<OffsetDateTime> STARTED_AT =
            DSL.field(DSL.name("started_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> FINISHED_AT =
            DSL.field(DSL.name("finished_at"), OffsetDateTime.class);
    private static final Field<String> ERROR = DSL.field(DSL.name("error"), String.class);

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
            String firePayloadJson,
            String fireGateActionId,
            String fireGatePayloadJson,
            String timezone,
            String misfirePolicy,
            String ownerAppCode) {
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String name = requireDisplayName(displayName);
        String cron = requireCron(cronExpression);
        String fireType = normalizeOptionalId(fireEventTypeId, "fireEventTypeId", 200);
        String firePayload = normalizePayload(fireType, firePayloadJson, "firePayloadJson");
        String gateAction = normalizeOptionalId(fireGateActionId, "fireGateActionId", 200);
        String gatePayload =
                normalizePayload(gateAction, fireGatePayloadJson, "fireGatePayloadJson");
        requireFireTarget(fireType, gateAction);
        String zone = requireTimezone(timezone);
        String misfire = requireMisfire(misfirePolicy);
        if (dsl.fetchExists(
                dsl.selectOne().from(JOB).where(OWNER_APP.eq(owner).and(JOB_ID_COL.eq(id)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job already exists");
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime next = computeNextRun(cron, zone, now, null);
        var insert =
                dsl.insertInto(JOB)
                        .set(JOB_ID_COL, id)
                        .set(OWNER_APP, owner)
                        .set(DISPLAY_NAME, name)
                        .set(CRON_EXPRESSION, cron)
                        .set(STATUS, SchedulerCodes.STATUS_ACTIVE)
                        .set(TIMEZONE, zone)
                        .set(MISFIRE_POLICY, misfire)
                        .set(NEXT_RUN_AT, next)
                        .setNull(LOCKED_UNTIL)
                        .setNull(LAST_RUN_AT)
                        .setNull(LAST_RUN_STATUS)
                        .set(CONSECUTIVE_FAILURES, 0)
                        .set(REVISION, 1L)
                        .set(CREATED_AT, now)
                        .set(UPDATED_AT, now);
        if (fireType == null)
            insert = insert.setNull(FIRE_EVENT_TYPE_ID).setNull(FIRE_PAYLOAD_JSON);
        else
            insert =
                    insert.set(FIRE_EVENT_TYPE_ID, fireType)
                            .set(FIRE_PAYLOAD_JSON, JSONB.valueOf(firePayload));
        if (gateAction == null)
            insert = insert.setNull(FIRE_GATE_ACTION_ID).setNull(FIRE_GATE_PAYLOAD_JSON);
        else
            insert =
                    insert.set(FIRE_GATE_ACTION_ID, gateAction)
                            .set(FIRE_GATE_PAYLOAD_JSON, JSONB.valueOf(gatePayload));
        insert.execute();
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Job update(
            String jobId,
            String displayName,
            String cronExpression,
            String fireEventTypeId,
            String firePayloadJson,
            String fireGateActionId,
            String fireGatePayloadJson,
            String timezone,
            String misfirePolicy,
            long expectedRevision,
            String ownerAppCode) {
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String name = requireDisplayName(displayName);
        String cron = requireCron(cronExpression);
        String fireType = normalizeOptionalId(fireEventTypeId, "fireEventTypeId", 200);
        String firePayload = normalizePayload(fireType, firePayloadJson, "firePayloadJson");
        String gateAction = normalizeOptionalId(fireGateActionId, "fireGateActionId", 200);
        String gatePayload =
                normalizePayload(gateAction, fireGatePayloadJson, "fireGatePayloadJson");
        requireFireTarget(fireType, gateAction);
        String zone = requireTimezone(timezone);
        String misfire = requireMisfire(misfirePolicy);
        Job current =
                find(id, owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Job not found"));
        OffsetDateTime next =
                computeNextRun(cron, zone, OffsetDateTime.now(ZoneOffset.UTC), current.lastRunAt());
        var update =
                dsl.update(JOB)
                        .set(DISPLAY_NAME, name)
                        .set(CRON_EXPRESSION, cron)
                        .set(TIMEZONE, zone)
                        .set(MISFIRE_POLICY, misfire)
                        .set(NEXT_RUN_AT, next)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime());
        if (fireType == null) {
            update.setNull(FIRE_EVENT_TYPE_ID).setNull(FIRE_PAYLOAD_JSON);
        } else {
            update.set(FIRE_EVENT_TYPE_ID, fireType)
                    .set(FIRE_PAYLOAD_JSON, JSONB.valueOf(firePayload));
        }
        if (gateAction == null) {
            update.setNull(FIRE_GATE_ACTION_ID).setNull(FIRE_GATE_PAYLOAD_JSON);
        } else {
            update.set(FIRE_GATE_ACTION_ID, gateAction)
                    .set(FIRE_GATE_PAYLOAD_JSON, JSONB.valueOf(gatePayload));
        }
        int updated =
                update.where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(JOB_ID_COL.eq(id))
                                        .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Job disable(String jobId, long expectedRevision, String ownerAppCode) {
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(JOB)
                        .set(STATUS, SchedulerCodes.STATUS_DISABLED)
                        .setNull(LOCKED_UNTIL)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(JOB_ID_COL.eq(id))
                                        .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Job> listActive() {
        return listActive(null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Job> listActive(String ownerAppCode) {
        var condition = STATUS.eq(SchedulerCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(OWNER_APP.eq(ownerFilter));
        return dsl.selectFrom(JOB)
                .where(condition)
                .orderBy(OWNER_APP.asc(), JOB_ID_COL.asc())
                .fetch(this::map);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Job> find(String jobId, String ownerAppCode) {
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(JOB)
                                .where(OWNER_APP.eq(owner).and(JOB_ID_COL.eq(id)))
                                .fetchOne())
                .map(this::map);
    }

    @Override
    @Transactional
    public Optional<Job> claimDue(
            String jobId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime now,
            int leaseSeconds) {
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (now == null) throw new IllegalArgumentException("now is required");
        if (leaseSeconds < 5 || leaseSeconds > 600)
            throw new IllegalArgumentException("leaseSeconds must be 5..600");
        OffsetDateTime leaseUntil = now.plusSeconds(leaseSeconds);
        int updated =
                dsl.update(JOB)
                        .set(LOCKED_UNTIL, leaseUntil)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(JOB_ID_COL.eq(id))
                                        .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision))
                                        .and(LOCKED_UNTIL.isNull().or(LOCKED_UNTIL.lt(now))))
                        .execute();
        if (updated != 1) return Optional.empty();
        return find(id, owner);
    }

    @Override
    @Transactional
    public Job recordRun(
            String jobId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime ranAt,
            String runStatus,
            OffsetDateTime nextRunAt,
            int maxConsecutiveFailures) {
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (ranAt == null) throw new IllegalArgumentException("ranAt is required");
        if (!SchedulerCodes.RUN_OK.equals(runStatus)
                && !SchedulerCodes.RUN_FAILED.equals(runStatus))
            throw new IllegalArgumentException("runStatus must be OK or FAILED");
        Record current =
                dsl.selectFrom(JOB)
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(JOB_ID_COL.eq(id))
                                        .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .fetchOne();
        if (current == null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job revision conflict");
        int failures =
                current.get(CONSECUTIVE_FAILURES) == null ? 0 : current.get(CONSECUTIVE_FAILURES);
        String nextStatus = SchedulerCodes.STATUS_ACTIVE;
        if (SchedulerCodes.RUN_OK.equals(runStatus)) {
            failures = 0;
        } else {
            failures = failures + 1;
            if (maxConsecutiveFailures > 0 && failures >= maxConsecutiveFailures)
                nextStatus = SchedulerCodes.STATUS_DISABLED;
        }
        var update =
                dsl.update(JOB)
                        .set(LAST_RUN_AT, ranAt)
                        .set(LAST_RUN_STATUS, runStatus)
                        .set(NEXT_RUN_AT, nextRunAt)
                        .set(CONSECUTIVE_FAILURES, failures)
                        .set(STATUS, nextStatus)
                        .setNull(LOCKED_UNTIL)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime());
        int updated =
                update.where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(JOB_ID_COL.eq(id))
                                        .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Job reschedule(
            String jobId, String ownerAppCode, long expectedRevision, OffsetDateTime nextRunAt) {
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(JOB)
                        .set(NEXT_RUN_AT, nextRunAt)
                        .setNull(LOCKED_UNTIL)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                OWNER_APP
                                        .eq(owner)
                                        .and(JOB_ID_COL.eq(id))
                                        .and(STATUS.eq(SchedulerCodes.STATUS_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Job revision conflict");
        return find(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Run appendRun(
            String runId,
            String jobId,
            String ownerAppCode,
            String status,
            String fireKind,
            OffsetDateTime startedAt,
            OffsetDateTime finishedAt,
            String error) {
        if (runId == null || runId.isBlank() || runId.length() > 64)
            throw new IllegalArgumentException("runId is required (max 64)");
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (!SchedulerCodes.RUN_OK.equals(status) && !SchedulerCodes.RUN_FAILED.equals(status))
            throw new IllegalArgumentException("run status must be OK or FAILED");
        if (!SchedulerCodes.FIRE_EVENT.equals(fireKind)
                && !SchedulerCodes.FIRE_GATE.equals(fireKind)
                && !SchedulerCodes.FIRE_BOTH.equals(fireKind))
            throw new IllegalArgumentException("fireKind must be EVENT, GATE, or BOTH");
        if (startedAt == null) throw new IllegalArgumentException("startedAt is required");
        String truncated =
                error == null || error.isBlank()
                        ? null
                        : (error.length() <= 1000 ? error.trim() : error.trim().substring(0, 1000));
        dsl.insertInto(RUN)
                .set(RUN_ID, runId.trim())
                .set(JOB_ID_COL, id)
                .set(OWNER_APP, owner)
                .set(STATUS, status)
                .set(FIRE_KIND, fireKind)
                .set(STARTED_AT, startedAt)
                .set(FINISHED_AT, finishedAt)
                .set(ERROR, truncated)
                .set(CREATED_AT, OffsetDateTime.now(ZoneOffset.UTC))
                .execute();
        return new Run(runId.trim(), id, owner, status, fireKind, startedAt, finishedAt, truncated);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Run> listRuns(String jobId, String ownerAppCode, int limit) {
        String id = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be 1..200");
        return dsl.selectFrom(RUN)
                .where(OWNER_APP.eq(owner).and(JOB_ID_COL.eq(id)))
                .orderBy(STARTED_AT.desc())
                .limit(limit)
                .fetch(
                        row ->
                                new Run(
                                        row.get(RUN_ID),
                                        row.get(JOB_ID_COL),
                                        row.get(OWNER_APP),
                                        row.get(STATUS),
                                        row.get(FIRE_KIND),
                                        row.get(STARTED_AT),
                                        row.get(FINISHED_AT),
                                        row.get(ERROR)));
    }

    static OffsetDateTime computeNextRun(
            String cronExpression, String timezone, OffsetDateTime from, OffsetDateTime lastRunAt) {
        CronExpression cron = CronExpression.parse(cronExpression);
        ZoneId zone = ZoneId.of(timezone);
        OffsetDateTime anchor = lastRunAt != null ? lastRunAt : from;
        var next = cron.next(anchor.toInstant().atZone(zone));
        return next == null ? null : next.toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
    }

    private Job map(Record row) {
        JSONB eventPayload = row.get(FIRE_PAYLOAD_JSON);
        JSONB gatePayload = row.get(FIRE_GATE_PAYLOAD_JSON);
        return new Job(
                row.get(JOB_ID_COL),
                row.get(DISPLAY_NAME),
                row.get(CRON_EXPRESSION),
                row.get(OWNER_APP),
                row.get(STATUS),
                row.get(FIRE_EVENT_TYPE_ID),
                eventPayload == null ? null : eventPayload.data(),
                row.get(FIRE_GATE_ACTION_ID),
                gatePayload == null ? null : gatePayload.data(),
                row.get(TIMEZONE) == null ? "UTC" : row.get(TIMEZONE),
                row.get(MISFIRE_POLICY) == null
                        ? SchedulerCodes.MISFIRE_FIRE_ONCE
                        : row.get(MISFIRE_POLICY),
                row.get(NEXT_RUN_AT),
                row.get(LOCKED_UNTIL),
                row.get(LAST_RUN_AT),
                row.get(LAST_RUN_STATUS),
                row.get(CONSECUTIVE_FAILURES) == null ? 0 : row.get(CONSECUTIVE_FAILURES),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private static void requireFireTarget(String fireEventTypeId, String fireGateActionId) {
        if (fireEventTypeId == null && fireGateActionId == null)
            throw new IllegalArgumentException(
                    "At least one fire target is required: fireEventTypeId or fireGateActionId");
    }

    private static String requireJobId(String jobId) {
        if (jobId == null || !JOB_ID.matcher(jobId).matches())
            throw new IllegalArgumentException("Invalid jobId");
        return jobId;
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

    private static String requireTimezone(String timezone) {
        String zone = timezone == null || timezone.isBlank() ? "UTC" : timezone.trim();
        try {
            ZoneId.of(zone);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid timezone", exception);
        }
        if (zone.length() > 64) throw new IllegalArgumentException("timezone max 64");
        return zone;
    }

    private static String requireMisfire(String misfirePolicy) {
        String policy =
                misfirePolicy == null || misfirePolicy.isBlank()
                        ? SchedulerCodes.MISFIRE_FIRE_ONCE
                        : misfirePolicy.trim();
        if (!SchedulerCodes.MISFIRE_SKIP.equals(policy)
                && !SchedulerCodes.MISFIRE_FIRE_ONCE.equals(policy))
            throw new IllegalArgumentException("misfirePolicy must be SKIP or FIRE_ONCE");
        return policy;
    }

    private static String normalizeOptionalId(String value, String name, int max) {
        if (value == null || value.isBlank()) return null;
        String trimmed = value.trim();
        if (trimmed.length() > max) throw new IllegalArgumentException(name + " max " + max);
        return trimmed;
    }

    private static String normalizePayload(String targetId, String payloadJson, String name) {
        if (targetId == null) {
            if (payloadJson != null && !payloadJson.isBlank())
                throw new IllegalArgumentException(name + " requires its fire target");
            return null;
        }
        if (payloadJson == null || payloadJson.isBlank()) return "{}";
        if (payloadJson.length() > 1_048_576)
            throw new IllegalArgumentException(name + " exceeds 1MiB");
        return payloadJson;
    }
}
