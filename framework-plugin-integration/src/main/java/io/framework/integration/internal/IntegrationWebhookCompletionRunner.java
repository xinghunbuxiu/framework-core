package io.framework.integration.internal;

import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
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
 * 单实例 LOCAL 完成：ACCEPTED → COMPLETED（ADR-0116）。 仅在 {@code io.framework.integration} ACTIVE（独占 SPI
 * 已注册）时工作。
 */
@Component
public class IntegrationWebhookCompletionRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(IntegrationWebhookCompletionRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.integration";

    private final IntegrationConnectionAccess connections;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int batchSize;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-integration-webhook-completion");
                        thread.setDaemon(true);
                        return thread;
                    });

    public IntegrationWebhookCompletionRunner(
            IntegrationConnectionService connections,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.integration.webhook.completion.poll-interval-ms:2000}")
                    long intervalMillis,
            @Value("${framework.integration.webhook.completion.batch-size:50}") int batchSize) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.integration.webhook.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException(
                    "framework.integration.webhook.completion.batch-size must be 1..500");
        this.connections = connections;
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
            LOGGER.warn("Integration webhook completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (IntegrationConnectionAccess.WebhookEvent event :
                connections.listAcceptedWebhooks(batchSize)) {
            try {
                connections.markWebhookCompleted(
                        event.eventId(), event.ownerAppCode(), event.revision());
            } catch (RuntimeException exception) {
                try {
                    connections.markWebhookFailed(
                            event.eventId(), event.ownerAppCode(), event.revision());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn(
                        "Integration webhook LOCAL completion failed for {}: {}",
                        event.eventId(),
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
