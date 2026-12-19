package io.framework.core.ai;

import io.framework.api.ai.AiModelAccess;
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
 * 单实例 LOCAL 完成：ACCEPTED → COMPLETED（ADR-0063）。
 * 仅在 {@code io.framework.ai} ACTIVE（独占 SPI 已注册）时工作。
 */
@Component
public class AiCompletionRunner {
    private static final Logger log = LoggerFactory.getLogger(AiCompletionRunner.class);
    private static final String OWNER_PLUGIN_ID = "io.framework.ai";

    private final AiModelAccess models;
    private final ExclusiveHostStoreSpiLifecycle exclusiveHostStores;
    private final long intervalMillis;
    private final int batchSize;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "framework-ai-completion");
            thread.setDaemon(true);
            return thread;
        });

    public AiCompletionRunner(
        AiModelService models,
        ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
        @Value("${framework.ai.completion.poll-interval-ms:2000}") long intervalMillis,
        @Value("${framework.ai.completion.batch-size:50}") int batchSize
    ) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException("framework.ai.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.ai.completion.batch-size must be 1..500");
        this.models = models;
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
            log.warn("AI completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID))
            return;
        for (AiModelAccess.Invocation invocation : models.listAccepted(batchSize)) {
            try {
                models.markCompleted(invocation.invocationId(), invocation.revision());
            } catch (RuntimeException exception) {
                try {
                    models.markFailed(invocation.invocationId(), invocation.revision());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                log.warn("AI LOCAL completion failed for {}: {}",
                    invocation.invocationId(), exception.toString());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
