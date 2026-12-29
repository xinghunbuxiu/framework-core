package io.framework.workflow.internal;

import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.workflow.WorkflowDefinitionAccess;
import jakarta.annotation.PreDestroy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 单实例执行引擎驱动：ACCEPTED → claim RUNNING → 走图直至 WAITING/COMPLETED（ADR-0133）。 仅在 {@code
 * io.framework.workflow} ACTIVE 时工作。
 */
@Component
public class WorkflowCompletionRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkflowCompletionRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.workflow";

    private static final int CLAIM_LEASE_SECONDS = 60;

    private final WorkflowDefinitionAccess definitions;

    private final WorkflowExecutionEngine engine;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int batchSize;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-workflow-completion");
                        thread.setDaemon(true);
                        return thread;
                    });

    public WorkflowCompletionRunner(
            WorkflowDefinitionService definitions,
            WorkflowExecutionEngine engine,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.workflow.completion.poll-interval-ms:2000}") long intervalMillis,
            @Value("${framework.workflow.completion.batch-size:50}") int batchSize) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.workflow.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException(
                    "framework.workflow.completion.batch-size must be 1..500");
        this.definitions = definitions;
        this.engine = engine;
        this.exclusiveHostStores = exclusiveHostStores;
        this.intervalMillis = intervalMillis;
        this.batchSize = batchSize;
    }

    @EventListener(PluginActivatedEvent.class)
    public void start() {
        executor.scheduleWithFixedDelay(
                this::drainSafely, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    void drainSafely() {
        try {
            drainOnce(OffsetDateTime.now(ZoneOffset.UTC));
        } catch (RuntimeException exception) {
            LOGGER.warn("Workflow completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce(OffsetDateTime now) {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (WorkflowDefinitionAccess.Instance accepted : definitions.listAccepted(batchSize)) {
            Optional<WorkflowDefinitionAccess.Instance> claimed =
                    definitions.claimRunning(
                            accepted.instanceId(),
                            accepted.ownerAppCode(),
                            accepted.revision(),
                            now,
                            CLAIM_LEASE_SECONDS);
            if (claimed.isEmpty()) continue;
            WorkflowDefinitionAccess.Instance running = claimed.get();
            try {
                engine.runUntilWaitOrEnd(running);
            } catch (RuntimeException exception) {
                try {
                    WorkflowDefinitionAccess.Instance latest =
                            definitions
                                    .findInstance(running.instanceId(), running.ownerAppCode())
                                    .orElse(running);
                    definitions.markFailed(
                            latest.instanceId(),
                            latest.ownerAppCode(),
                            latest.revision(),
                            exception.toString());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn(
                        "Workflow execution failed for {}: {}",
                        running.instanceId(),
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
