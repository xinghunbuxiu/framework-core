package io.framework.core.scheduler;

import io.framework.api.event.EventOutboxAccess;
import io.framework.api.scheduler.SchedulerJobAccess;
import io.framework.core.event.EventOutboxAccessConfiguration;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import io.framework.core.plugin.PluginServiceRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 单实例进程内任务触发器（ADR-0013 / ADR-0036 / ADR-0043）。
 * 可选 fire_event_type_id：经 Host EventOutboxAccess 追加 outbox（无 Event 插件 JAR 依赖）。
 * 仅在 {@code io.framework.scheduler} ACTIVE 时工作。
 */
@Component
public class SchedulerJobRunner {
    private static final Logger log = LoggerFactory.getLogger(SchedulerJobRunner.class);
    private static final String OWNER_PLUGIN_ID = "io.framework.scheduler";
    private static final String EVENT_PLUGIN_ID = "io.framework.event";

    private final SchedulerJobAccess jobs;
    private final ExclusiveHostStoreSpiLifecycle exclusiveHostStores;
    private final PluginServiceRegistry services;
    private final long intervalMillis;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "framework-scheduler-jobs");
            thread.setDaemon(true);
            return thread;
        });

    public SchedulerJobRunner(
        SchedulerJobService jobs,
        ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
        PluginServiceRegistry services,
        @Value("${framework.scheduler.poll-interval-ms:2000}") long intervalMillis
    ) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException("framework.scheduler.poll-interval-ms must be >= 200");
        this.jobs = jobs;
        this.exclusiveHostStores = exclusiveHostStores;
        this.services = services;
        this.intervalMillis = intervalMillis;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        executor.scheduleWithFixedDelay(this::tickSafely, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    void tickSafely() {
        try {
            tickOnce(OffsetDateTime.now(ZoneOffset.UTC));
        } catch (RuntimeException exception) {
            log.warn("Scheduler tick failed: {}", exception.toString());
        }
    }

    void tickOnce(OffsetDateTime now) {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID))
            return;
        for (SchedulerJobAccess.Job job : jobs.listActive()) {
            if (!due(job, now))
                continue;
            try {
                fireOptionalEvent(job);
                jobs.recordRun(job.jobId(), job.revision(), now, SchedulerCodes.RUN_OK);
            } catch (RuntimeException exception) {
                try {
                    jobs.recordRun(job.jobId(), job.revision(), now, SchedulerCodes.RUN_FAILED);
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                log.warn("Scheduler job {} failed: {}", job.jobId(), exception.toString());
            }
        }
    }

    private void fireOptionalEvent(SchedulerJobAccess.Job job) {
        String eventTypeId = job.fireEventTypeId();
        if (eventTypeId == null || eventTypeId.isBlank())
            return;
        if (!exclusiveHostStores.isRegisteredForOwner(EVENT_PLUGIN_ID))
            throw new IllegalStateException("Event plugin inactive; cannot fire " + eventTypeId);
        EventOutboxAccess outbox = services.resolve(
                EventOutboxAccessConfiguration.SERVICE_ID,
                EventOutboxAccessConfiguration.CONTRACT_VERSION,
                EventOutboxAccess.class)
            .orElseThrow(() -> new IllegalStateException("Event outbox SPI unavailable"));
        String payload = job.firePayloadJson() == null || job.firePayloadJson().isBlank()
            ? "{}"
            : job.firePayloadJson();
        outbox.append("evt_" + UUID.randomUUID(), eventTypeId, payload);
    }

    private static boolean due(SchedulerJobAccess.Job job, OffsetDateTime now) {
        CronExpression cron;
        try {
            cron = CronExpression.parse(job.cronExpression());
        } catch (IllegalArgumentException exception) {
            return false;
        }
        OffsetDateTime anchor = job.lastRunAt() != null ? job.lastRunAt() : job.createdAt();
        if (anchor == null)
            return true;
        var next = cron.next(anchor.toInstant().atZone(ZoneOffset.UTC));
        if (next == null)
            return false;
        return !next.toInstant().isAfter(now.toInstant());
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
