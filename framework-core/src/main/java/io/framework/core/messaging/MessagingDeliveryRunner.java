package io.framework.core.messaging;

import io.framework.api.messaging.MessagingChannelAccess;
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
 * 单实例 LOCAL 投递：ACCEPTED → DELIVERED（ADR-0059）。
 * 仅在 {@code io.framework.messaging} ACTIVE（独占 SPI 已注册）时工作。
 */
@Component
public class MessagingDeliveryRunner {
    private static final Logger log = LoggerFactory.getLogger(MessagingDeliveryRunner.class);
    private static final String OWNER_PLUGIN_ID = "io.framework.messaging";

    private final MessagingChannelAccess channels;
    private final ExclusiveHostStoreSpiLifecycle exclusiveHostStores;
    private final long intervalMillis;
    private final int batchSize;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "framework-messaging-delivery");
            thread.setDaemon(true);
            return thread;
        });

    public MessagingDeliveryRunner(
        MessagingChannelService channels,
        ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
        @Value("${framework.messaging.delivery.poll-interval-ms:2000}") long intervalMillis,
        @Value("${framework.messaging.delivery.batch-size:50}") int batchSize
    ) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException("framework.messaging.delivery.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.messaging.delivery.batch-size must be 1..500");
        this.channels = channels;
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
            log.warn("Messaging delivery drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID))
            return;
        for (MessagingChannelAccess.Message message : channels.listAccepted(batchSize)) {
            try {
                channels.markDelivered(message.messageId(), message.revision());
            } catch (RuntimeException exception) {
                try {
                    channels.markFailed(message.messageId(), message.revision());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                log.warn("Messaging LOCAL delivery failed for {}: {}",
                    message.messageId(), exception.toString());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
