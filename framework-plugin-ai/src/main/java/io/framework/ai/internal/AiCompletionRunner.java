package io.framework.ai.internal;

import io.framework.api.ai.AiModelAccess;
import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.security.DiagnosticRedaction;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 单实例调用执行：ACCEPTED → LocalAiProvider → COMPLETED / FAILED（ADR-0136/0155）。 仅在 {@code
 * io.framework.ai} ACTIVE（独占 SPI 已注册）时工作。
 */
@Component
public class AiCompletionRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(AiCompletionRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.ai";

    private final AiModelAccess models;

    private final LocalAiProvider provider;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int batchSize;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-ai-completion");
                        thread.setDaemon(true);
                        return thread;
                    });

    public AiCompletionRunner(
            AiModelService models,
            LocalAiProvider provider,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.ai.completion.poll-interval-ms:2000}") long intervalMillis,
            @Value("${framework.ai.completion.batch-size:50}") int batchSize) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.ai.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.ai.completion.batch-size must be 1..500");
        this.models = models;
        this.provider = provider;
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
            drainOnce();
        } catch (RuntimeException exception) {
            LOGGER.warn("AI completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (AiModelAccess.Invocation invocation : models.listAccepted(batchSize)) {
            try {
                String output = provider.complete(invocation);
                models.markCompleted(
                        invocation.invocationId(),
                        invocation.ownerAppCode(),
                        invocation.revision(),
                        output);
            } catch (RuntimeException exception) {
                String safe = DiagnosticRedaction.redact(exception.toString());
                try {
                    models.markFailed(
                            invocation.invocationId(),
                            invocation.ownerAppCode(),
                            invocation.revision(),
                            safe);
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn("AI completion failed for {}: {}", invocation.invocationId(), safe);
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
