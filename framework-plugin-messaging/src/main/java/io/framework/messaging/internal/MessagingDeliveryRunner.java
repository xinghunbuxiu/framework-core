package io.framework.messaging.internal;

import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import jakarta.annotation.PreDestroy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 单实例 Provider 投递：ACCEPTED → claim SENDING → Provider.send →
 * SENT/DELIVERED/FAILED/UNKNOWN（ADR-0132/0166）。 仅在 {@code io.framework.messaging} ACTIVE（独占 SPI
 * 已注册）时工作。
 */
@Component
public class MessagingDeliveryRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(MessagingDeliveryRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.messaging";

    private static final int CLAIM_LEASE_SECONDS = 60;

    private final MessagingChannelAccess channels;

    private final MessagingDeliveryProvider provider;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int batchSize;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-messaging-delivery");
                        thread.setDaemon(true);
                        return thread;
                    });

    public MessagingDeliveryRunner(
            MessagingChannelService channels,
            MessagingDeliveryProvider provider,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.messaging.delivery.poll-interval-ms:2000}") long intervalMillis,
            @Value("${framework.messaging.delivery.batch-size:50}") int batchSize) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.messaging.delivery.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException(
                    "framework.messaging.delivery.batch-size must be 1..500");
        this.channels = channels;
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
            drainOnce(OffsetDateTime.now(ZoneOffset.UTC));
        } catch (RuntimeException exception) {
            LOGGER.warn("Messaging delivery drain failed: {}", exception.toString());
        }
    }

    void drainOnce(OffsetDateTime now) {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (MessagingChannelAccess.Message accepted : channels.listAccepted(batchSize)) {
            Optional<MessagingChannelAccess.Message> claimed =
                    channels.claimSending(
                            accepted.messageId(),
                            accepted.ownerAppCode(),
                            accepted.revision(),
                            now,
                            CLAIM_LEASE_SECONDS);
            if (claimed.isEmpty()) continue;
            MessagingChannelAccess.Message sending = claimed.get();
            try {
                MessagingChannelAccess.Channel channel =
                        channels.findActive(sending.channelId(), sending.ownerAppCode())
                                .orElseThrow(
                                        () ->
                                                new IllegalStateException(
                                                        "channel inactive: "
                                                                + sending.channelId()));
                MessagingDeliveryProvider.SendResult result = provider.send(sending, channel);
                applyResult(sending, result);
            } catch (RuntimeException exception) {
                try {
                    channels.markFailed(
                            sending.messageId(),
                            sending.ownerAppCode(),
                            sending.revision(),
                            exception.toString());
                    channels.appendReceipt(
                            "rcpt_" + UUID.randomUUID(),
                            sending.messageId(),
                            sending.ownerAppCode(),
                            MessagingCodes.PROVIDER_NONE,
                            MessagingCodes.RECEIPT_FAILED,
                            null,
                            "{\"error\":" + quote(exception.toString()) + "}");
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn(
                        "Messaging delivery failed for {}: {}",
                        sending.messageId(),
                        exception.toString());
            }
        }
    }

    private void applyResult(
            MessagingChannelAccess.Message sending, MessagingDeliveryProvider.SendResult result) {
        if (result == null || result.outcome() == null)
            throw new IllegalStateException("Provider returned null outcome");
        String providerRef =
                result.providerRef() == null || result.providerRef().isBlank()
                        ? MessagingCodes.PROVIDER_NONE
                        : result.providerRef();
        String owner = sending.ownerAppCode();
        switch (result.outcome()) {
            case DELIVERED -> {
                channels.markDelivered(
                        sending.messageId(),
                        owner,
                        sending.revision(),
                        providerRef,
                        result.providerMessageId());
                channels.appendReceipt(
                        "rcpt_" + UUID.randomUUID(),
                        sending.messageId(),
                        owner,
                        providerRef,
                        MessagingCodes.RECEIPT_DELIVERED,
                        result.providerMessageId(),
                        null);
            }
            case SENT -> {
                channels.markSent(
                        sending.messageId(),
                        owner,
                        sending.revision(),
                        providerRef,
                        result.providerMessageId());
                channels.appendReceipt(
                        "rcpt_" + UUID.randomUUID(),
                        sending.messageId(),
                        owner,
                        providerRef,
                        MessagingCodes.RECEIPT_SENT,
                        result.providerMessageId(),
                        null);
            }
            case FAILED -> {
                channels.markFailed(
                        sending.messageId(),
                        owner,
                        sending.revision(),
                        result.error() == null ? "provider failed" : result.error());
                channels.appendReceipt(
                        "rcpt_" + UUID.randomUUID(),
                        sending.messageId(),
                        owner,
                        providerRef,
                        MessagingCodes.RECEIPT_FAILED,
                        result.providerMessageId(),
                        result.error() == null
                                ? null
                                : "{\"error\":" + quote(result.error()) + "}");
            }
            case UNKNOWN -> {
                channels.markUnknown(
                        sending.messageId(),
                        owner,
                        sending.revision(),
                        providerRef,
                        result.providerMessageId(),
                        result.error() == null ? "provider result unknown" : result.error());
                channels.appendReceipt(
                        "rcpt_" + UUID.randomUUID(),
                        sending.messageId(),
                        owner,
                        providerRef,
                        MessagingCodes.RECEIPT_UNKNOWN,
                        result.providerMessageId(),
                        result.error() == null
                                ? null
                                : "{\"error\":" + quote(result.error()) + "}");
            }
        }
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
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
