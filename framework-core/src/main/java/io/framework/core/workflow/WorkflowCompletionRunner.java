package io.framework.core.workflow;

import io.framework.api.workflow.WorkflowDefinitionAccess;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 单实例 LOCAL 完成：ACCEPTED → COMPLETED（ADR-0060）。
 * 仅在 {@code io.framework.workflow} ACTIVE（独占 SPI 已注册）时工作。
 */
@Component
public class WorkflowCompletionRunner {
    private static final Logger log = LoggerFactory.getLogger(WorkflowCompletionRunner.class);
    private static final String OWNER_PLUGIN_ID = "io.framework.workflow";

    private final WorkflowDefinitionAccess definitions;
    private final ExclusiveHostStoreSpiLifecycle exclusiveHostStores;
    private final long intervalMillis;
    private final int batchSize;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "framework-workflow-completion");
            thread.setDaemon(true);
            return thread;
        });

    public WorkflowCompletionRunner(
        WorkflowDefinitionService definitions,
        ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
        @Value("${framework.workflow.completion.poll-interval-ms:2000}") long intervalMillis,
        @Value("${framework.workflow.completion.batch-size:50}") int batchSize
    ) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException("framework.workflow.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.workflow.completion.batch-size must be 1..500");
        this.definitions = definitions;
        this.exclusiveHostStores = exclusiveHostStores;
        this.intervalMillis = intervalMillis;
        this.batchSize = batchSize;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        executor.scheduleWithFixedDelay(this::drainSafely, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    void drainSafely() {
        try {
            drainOnce();
        } catch (RuntimeException exception) {
            log.warn("Workflow completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID))
            return;
        for (WorkflowDefinitionAccess.Instance instance : definitions.listAccepted(batchSize)) {
            try {
                definitions.markCompleted(instance.instanceId(), instance.revision());
            } catch (RuntimeException exception) {
                try {
                    definitions.markFailed(instance.instanceId(), instance.revision());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                log.warn("Workflow LOCAL completion failed for {}: {}",
                    instance.instanceId(), exception.toString());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
