package io.framework.scheduler.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.gate.ServiceActionInvoker;
import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.scheduler.SchedulerJobAccess;
import jakarta.annotation.PreDestroy;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

/**
 * 单实例进程内任务触发器（ADR-0013 / ADR-0036 / ADR-0043 / ADR-0131 / ADR-0147）。 到期任务必须配置 Event 和/或 Gate
 * 真实目标；禁止无目标空跑标 OK。 失败退避 + 连续失败终态禁用；触发有超时。
 */
@Component
public class SchedulerJobRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(SchedulerJobRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.scheduler";

    private static final String EVENT_PLUGIN_ID = "io.framework.event";

    private static final int CLAIM_LEASE_SECONDS = 60;

    private final SchedulerJobAccess jobs;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final PluginRuntimeAccess services;

    private final ServiceActionInvoker gateInvoker;

    private final ObjectMapper mapper;

    private final long intervalMillis;

    private final int fireTimeoutSeconds;

    private final int maxConsecutiveFailures;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-scheduler-jobs");
                        thread.setDaemon(true);
                        return thread;
                    });

    private final ExecutorService fireExecutor =
            Executors.newCachedThreadPool(
                    r -> {
                        Thread thread = new Thread(r, "framework-scheduler-fire");
                        thread.setDaemon(true);
                        return thread;
                    });

    public SchedulerJobRunner(
            SchedulerJobService jobs,
            PluginRuntimeAccess exclusiveHostStores,
            PluginRuntimeAccess services,
            ServiceActionInvoker gateInvoker,
            ObjectMapper mapper,
            @Value("${framework.scheduler.poll-interval-ms:2000}") long intervalMillis,
            @Value("${framework.scheduler.fire-timeout-seconds:30}") int fireTimeoutSeconds,
            @Value("${framework.scheduler.max-consecutive-failures:5}")
                    int maxConsecutiveFailures) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.scheduler.poll-interval-ms must be >= 200");
        if (fireTimeoutSeconds < 1 || fireTimeoutSeconds > 600)
            throw new IllegalArgumentException(
                    "framework.scheduler.fire-timeout-seconds must be 1..600");
        if (maxConsecutiveFailures < 0 || maxConsecutiveFailures > 100)
            throw new IllegalArgumentException(
                    "framework.scheduler.max-consecutive-failures must be 0..100");
        this.jobs = jobs;
        this.exclusiveHostStores = exclusiveHostStores;
        this.services = services;
        this.gateInvoker = gateInvoker;
        this.mapper = mapper;
        this.intervalMillis = intervalMillis;
        this.fireTimeoutSeconds = fireTimeoutSeconds;
        this.maxConsecutiveFailures = maxConsecutiveFailures;
    }

    @EventListener(PluginActivatedEvent.class)
    public void start() {
        executor.scheduleWithFixedDelay(
                this::tickSafely, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    void tickSafely() {
        try {
            tickOnce(OffsetDateTime.now(ZoneOffset.UTC));
        } catch (RuntimeException exception) {
            LOGGER.warn("Scheduler tick failed: {}", exception.toString());
        }
    }

    void tickOnce(OffsetDateTime now) {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (SchedulerJobAccess.Job job : jobs.listActive()) {
            if (!due(job, now)) continue;
            Optional<SchedulerJobAccess.Job> claimed =
                    jobs.claimDue(
                            job.jobId(),
                            job.ownerAppCode(),
                            job.revision(),
                            now,
                            CLAIM_LEASE_SECONDS);
            if (claimed.isEmpty()) continue;
            SchedulerJobAccess.Job locked = claimed.get();
            try {
                if (shouldSkipMisfire(locked, now)) {
                    OffsetDateTime next =
                            SchedulerJobService.computeNextRun(
                                    locked.cronExpression(), locked.timezone(), now, now);
                    jobs.reschedule(locked.jobId(), locked.ownerAppCode(), locked.revision(), next);
                    continue;
                }
                fireRequiredTargets(locked, now);
            } catch (RuntimeException exception) {
                finishFailed(locked, now, exception);
            }
        }
    }

    private void fireRequiredTargets(SchedulerJobAccess.Job job, OffsetDateTime now) {
        boolean fireEvent = job.fireEventTypeId() != null && !job.fireEventTypeId().isBlank();
        boolean fireGate = job.fireGateActionId() != null && !job.fireGateActionId().isBlank();
        if (!fireEvent && !fireGate)
            throw new IllegalStateException(
                    "Job " + job.jobId() + " has no fire target (event or gate)");
        OffsetDateTime started = now;
        String fireKind =
                fireEvent && fireGate
                        ? SchedulerCodes.FIRE_BOTH
                        : (fireEvent ? SchedulerCodes.FIRE_EVENT : SchedulerCodes.FIRE_GATE);
        try {
            fireExecutor
                    .submit(
                            () -> {
                                if (fireEvent) publishEvent(job);
                                if (fireGate) invokeGate(job);
                                return null;
                            })
                    .get(fireTimeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException timeout) {
            throw new IllegalStateException(
                    "Scheduler fire timed out after " + fireTimeoutSeconds + "s", timeout);
        } catch (ExecutionException execution) {
            Throwable cause = execution.getCause() == null ? execution : execution.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(cause);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Scheduler fire interrupted", interrupted);
        }
        OffsetDateTime finished = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime next =
                SchedulerJobService.computeNextRun(
                        job.cronExpression(), job.timezone(), finished, finished);
        jobs.recordRun(
                job.jobId(),
                job.ownerAppCode(),
                job.revision(),
                finished,
                SchedulerCodes.RUN_OK,
                next,
                maxConsecutiveFailures);
        jobs.appendRun(
                "run_" + UUID.randomUUID(),
                job.jobId(),
                job.ownerAppCode(),
                SchedulerCodes.RUN_OK,
                fireKind,
                started,
                finished,
                null);
    }

    private void finishFailed(
            SchedulerJobAccess.Job job, OffsetDateTime started, RuntimeException exception) {
        OffsetDateTime finished = OffsetDateTime.now(ZoneOffset.UTC);
        int nextFailures = job.consecutiveFailures() + 1;
        OffsetDateTime next = backoffNext(finished, nextFailures);
        boolean fireEvent = job.fireEventTypeId() != null && !job.fireEventTypeId().isBlank();
        boolean fireGate = job.fireGateActionId() != null && !job.fireGateActionId().isBlank();
        String fireKind =
                fireEvent && fireGate
                        ? SchedulerCodes.FIRE_BOTH
                        : (fireEvent
                                ? SchedulerCodes.FIRE_EVENT
                                : (fireGate
                                        ? SchedulerCodes.FIRE_GATE
                                        : SchedulerCodes.FIRE_EVENT));
        try {
            jobs.recordRun(
                    job.jobId(),
                    job.ownerAppCode(),
                    job.revision(),
                    finished,
                    SchedulerCodes.RUN_FAILED,
                    next,
                    maxConsecutiveFailures);
            jobs.appendRun(
                    "run_" + UUID.randomUUID(),
                    job.jobId(),
                    job.ownerAppCode(),
                    SchedulerCodes.RUN_FAILED,
                    fireKind,
                    started,
                    finished,
                    exception.toString());
        } catch (RuntimeException markFailure) {
            exception.addSuppressed(markFailure);
        }
        LOGGER.warn("Scheduler job {} failed: {}", job.jobId(), exception.toString());
    }

    static OffsetDateTime backoffNext(OffsetDateTime from, int consecutiveFailures) {
        long delaySeconds = Math.min(300, 1L << Math.min(8, Math.max(1, consecutiveFailures)));
        return from.plusSeconds(delaySeconds);
    }

    private void publishEvent(SchedulerJobAccess.Job job) {
        if (!exclusiveHostStores.isRegisteredForOwner(EVENT_PLUGIN_ID))
            throw new IllegalStateException(
                    "Event plugin inactive; cannot fire " + job.fireEventTypeId());
        EventOutboxAccess outbox =
                services.resolve(
                                EventOutboxAccess.SERVICE_ID,
                                EventOutboxAccess.CONTRACT_VERSION,
                                EventOutboxAccess.class)
                        .orElseThrow(
                                () -> new IllegalStateException("Event outbox SPI unavailable"));
        String payload =
                job.firePayloadJson() == null || job.firePayloadJson().isBlank()
                        ? "{}"
                        : job.firePayloadJson();
        outbox.append("evt_" + UUID.randomUUID(), job.fireEventTypeId(), payload);
    }

    private void invokeGate(SchedulerJobAccess.Job job) {
        JsonNode input;
        try {
            String raw =
                    job.fireGatePayloadJson() == null || job.fireGatePayloadJson().isBlank()
                            ? "{}"
                            : job.fireGatePayloadJson();
            input = mapper.readTree(raw);
        } catch (Exception exception) {
            throw new IllegalStateException("Invalid fireGatePayloadJson", exception);
        }
        gateInvoker.invoke(job.fireGateActionId(), input, UUID.randomUUID());
    }

    /** SKIP：若调度点之后至少又错过一个完整 cron 间隔，则只推进 next，不触发目标。 */
    private static boolean shouldSkipMisfire(SchedulerJobAccess.Job job, OffsetDateTime now) {
        if (!SchedulerCodes.MISFIRE_SKIP.equals(job.misfirePolicy())) return false;
        OffsetDateTime scheduled = job.nextRunAt();
        if (scheduled == null || !scheduled.isBefore(now)) return false;
        try {
            CronExpression cron = CronExpression.parse(job.cronExpression());
            ZoneId zone = ZoneId.of(job.timezone() == null ? "UTC" : job.timezone());
            var afterScheduled = cron.next(scheduled.toInstant().atZone(zone));
            return afterScheduled != null && !afterScheduled.toInstant().isAfter(now.toInstant());
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static boolean due(SchedulerJobAccess.Job job, OffsetDateTime now) {
        if (job.lockedUntil() != null && !job.lockedUntil().isBefore(now)) return false;
        if (job.nextRunAt() != null) return !job.nextRunAt().isAfter(now);
        try {
            CronExpression cron = CronExpression.parse(job.cronExpression());
            ZoneId zone = ZoneId.of(job.timezone() == null ? "UTC" : job.timezone());
            OffsetDateTime anchor = job.lastRunAt() != null ? job.lastRunAt() : job.createdAt();
            if (anchor == null) return true;
            var next = cron.next(anchor.toInstant().atZone(zone));
            if (next == null) return false;
            return !next.toInstant().isAfter(now.toInstant());
        } catch (RuntimeException exception) {
            return false;
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
        fireExecutor.shutdownNow();
    }

    @Override
    public java.util.Collection<java.util.concurrent.ExecutorService> executors() {
        return java.util.List.of(executor, fireExecutor);
    }
}
