package io.framework.api.scheduler;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 调度中心一等插件的持久任务定义与执行账本。
 *
 * <p>服务标识：{@code framework.scheduler.job} / {@code 1.0.0}（ADR-0036/0043/0076/0131/0147/0167）。
 *
 * <p>{@code jobId}/{@code runId} 在 APP 内唯一；Gate 必须传 CallerApp owner。
 */
public interface SchedulerJobAccess {
    String SERVICE_ID = "framework.scheduler.job";
    String CONTRACT_VERSION = "1.0.0";

    record Job(
            String jobId,
            String displayName,
            String cronExpression,
            String ownerAppCode,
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
            OffsetDateTime updatedAt) {}

    record Run(
            String runId,
            String jobId,
            String ownerAppCode,
            String status,
            String fireKind,
            OffsetDateTime startedAt,
            OffsetDateTime finishedAt,
            String error) {}

    Job create(
            String jobId,
            String displayName,
            String cronExpression,
            String fireEventTypeId,
            String firePayloadJson,
            String fireGateActionId,
            String fireGatePayloadJson,
            String timezone,
            String misfirePolicy,
            String ownerAppCode);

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
            long expectedRevision,
            String ownerAppCode);

    Job disable(String jobId, long expectedRevision, String ownerAppCode);

    /**
     * Host-internal enumeration of all ACTIVE jobs（含跨 APP）。 Gate 必须用 {@link #listActive(String)}。
     */
    List<Job> listActive();

    /** 按归属过滤 ACTIVE jobs；Gate 路径必填 {@code ownerAppCode}。 */
    List<Job> listActive(String ownerAppCode);

    Optional<Job> find(String jobId, String ownerAppCode);

    /** 单实例互斥领取到期任务：成功则持有 {@code lockedUntil} 租约并递增 revision。 */
    Optional<Job> claimDue(
            String jobId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime now,
            int leaseSeconds);

    /**
     * 记录一次执行结果；FAILED 时累加 consecutiveFailures，达到 {@code maxConsecutiveFailures} 则 DISABLED（失败终态）。
     *
     * @param maxConsecutiveFailures ≤0 表示永不因连续失败自动停用
     */
    Job recordRun(
            String jobId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime ranAt,
            String runStatus,
            OffsetDateTime nextRunAt,
            int maxConsecutiveFailures);

    default Job recordRun(
            String jobId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime ranAt,
            String runStatus,
            OffsetDateTime nextRunAt) {
        return recordRun(jobId, ownerAppCode, expectedRevision, ranAt, runStatus, nextRunAt, 0);
    }

    /** 仅推进 {@code nextRunAt} 并释放租约（例如 misfire SKIP），不改写 last_run_*。 */
    Job reschedule(
            String jobId, String ownerAppCode, long expectedRevision, OffsetDateTime nextRunAt);

    Run appendRun(
            String runId,
            String jobId,
            String ownerAppCode,
            String status,
            String fireKind,
            OffsetDateTime startedAt,
            OffsetDateTime finishedAt,
            String error);

    List<Run> listRuns(String jobId, String ownerAppCode, int limit);
}
