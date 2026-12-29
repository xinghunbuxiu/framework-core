package io.framework.workflow.internal;

import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import jakarta.annotation.PreDestroy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 人工任务超时：OPEN 超过阈值则 reject + 实例 FAILED（ADR-0148）。 */
@Component
public class WorkflowHumanTimeoutRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkflowHumanTimeoutRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.workflow";

    private final WorkflowDefinitionAccess definitions;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int timeoutSeconds;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-workflow-human-timeout");
                        thread.setDaemon(true);
                        return thread;
                    });

    public WorkflowHumanTimeoutRunner(
            WorkflowDefinitionService definitions,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.workflow.human-timeout-poll-ms:5000}") long intervalMillis,
            @Value("${framework.workflow.human-task-timeout-seconds:86400}") int timeoutSeconds) {
        if (intervalMillis < 500)
            throw new IllegalArgumentException(
                    "framework.workflow.human-timeout-poll-ms must be >= 500");
        if (timeoutSeconds < 5 || timeoutSeconds > 30 * 24 * 3600)
            throw new IllegalArgumentException(
                    "framework.workflow.human-task-timeout-seconds must be 5..2592000");
        this.definitions = definitions;
        this.exclusiveHostStores = exclusiveHostStores;
        this.intervalMillis = intervalMillis;
        this.timeoutSeconds = timeoutSeconds;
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
            LOGGER.warn("Workflow human timeout tick failed: {}", exception.toString());
        }
    }

    void tickOnce(OffsetDateTime now) {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        OffsetDateTime cutoff = now.minusSeconds(timeoutSeconds);
        for (WorkflowDefinitionAccess.Task task :
                definitions.listOpenTasksCreatedBefore(cutoff, 50)) {
            try {
                definitions.rejectTaskAndFail(
                        task.taskId(),
                        task.ownerAppCode(),
                        "{\"timeout\":true,\"timeoutSeconds\":" + timeoutSeconds + "}");
            } catch (RuntimeException exception) {
                LOGGER.warn(
                        "Workflow task timeout reject failed task={}: {}",
                        task.taskId(),
                        exception.toString());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    @Override
    public java.util.Collection<java.util.concurrent.ExecutorService> executors() {
        return java.util.List.of(executor);
    }
}
