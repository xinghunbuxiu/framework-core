package io.framework.api.scheduler;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 调度中心一等插件的持久任务定义。
 *
 * <p>服务标识：{@code framework.scheduler.job} / {@code 1.0.0}（ADR-0036/0043/0076）。
 */
public interface SchedulerJobAccess {

    record Job(
        String jobId,
        String displayName,
        String cronExpression,
        String status,
        String fireEventTypeId,
        String firePayloadJson,
        OffsetDateTime lastRunAt,
        String lastRunStatus,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Job create(
        String jobId,
        String displayName,
        String cronExpression,
        String fireEventTypeId,
        String firePayloadJson
    );

    Job update(
        String jobId,
        String displayName,
        String cronExpression,
        String fireEventTypeId,
        String firePayloadJson,
        long expectedRevision
    );

    Job disable(String jobId, long expectedRevision);

    List<Job> listActive();

    Optional<Job> find(String jobId);

    Job recordRun(String jobId, long expectedRevision, OffsetDateTime ranAt, String runStatus);
}
