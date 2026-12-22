package io.framework.api.scheduler;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 调度中心一等插件的持久任务定义与执行账本。
 *
 * <p>服务标识：{@code framework.scheduler.job} / {@code 1.0.0}（ADR-0036/0043/0076/0131/0147）。
 */
public interface SchedulerJobAccess {

    record Job(
        String jobId,
        String displayName,
        String cronExpression,
        String status,
        String fireEventTypeId,
        String firePayloadJson,
        String fireGateActionId,
        String fireGatePayloadJson,
        String timezone,
        String misfirePolicy,
        OffsetDateTime nextRunAt,
        OffsetDateTime lockedUntil,
        OffsetDateTime lastRunAt,
        String lastRunStatus,
        int consecutiveFailures,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Run(
        String runId,
        String jobId,
        String status,
        String fireKind,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt,
        String error
    ) {}

    Job create(
        String jobId,
        String displayName,
        String cronExpression,
        String fireEventTypeId,
        String firePayloadJson,
        String fireGateActionId,
        String fireGatePayloadJson,
        String timezone,
        String misfirePolicy
    );

    Job update(
        String jobId,
        String displayName,
        String cronExpression,
        String fireEventTypeId,
        String firePayloadJson,
        String fireGateActionId,
        String fireGatePayloadJson,
        String timezone,
        String misfirePolicy,
        long expectedRevision
    );

    Job disable(String jobId, long expectedRevision);

    List<Job> listActive();

    Optional<Job> find(String jobId);

    /**
     * 单实例互斥领取到期任务：成功则持有 {@code lockedUntil} 租约并递增 revision。
     */
    Optional<Job> claimDue(String jobId, long expectedRevision, OffsetDateTime now, int leaseSeconds);

    /**
     * 记录一次执行结果；FAILED 时累加 consecutiveFailures，达到
     * {@code maxConsecutiveFailures} 则 DISABLED（失败终态）。
     *
     * @param maxConsecutiveFailures ≤0 表示永不因连续失败自动停用
     */
    Job recordRun(
        String jobId,
        long expectedRevision,
        OffsetDateTime ranAt,
        String runStatus,
        OffsetDateTime nextRunAt,
        int maxConsecutiveFailures
    );

    default Job recordRun(
        String jobId,
        long expectedRevision,
        OffsetDateTime ranAt,
        String runStatus,
        OffsetDateTime nextRunAt
    ) {
        return recordRun(jobId, expectedRevision, ranAt, runStatus, nextRunAt, 0);
    }

    /**
     * 仅推进 {@code nextRunAt} 并释放租约（例如 misfire SKIP），不改写 last_run_*。
     */
    Job reschedule(String jobId, long expectedRevision, OffsetDateTime nextRunAt);

    Run appendRun(
        String runId,
        String jobId,
        String status,
        String fireKind,
        OffsetDateTime startedAt,
        OffsetDateTime finishedAt,
        String error
    );

    List<Run> listRuns(String jobId, int limit);
}
