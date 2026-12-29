package io.framework.payment.internal;

import io.framework.api.payment.PaymentAccountAccess;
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
 * 单实例完成：订单 ACCEPTED → 渠道证据 → COMPLETED（ADR-0066/0072）。 仅在 {@code io.framework.payment} ACTIVE（独占
 * SPI 已注册）时工作。
 */
@Component
public class PaymentOrderCompletionRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(PaymentOrderCompletionRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.payment";

    private final PaymentAccountAccess accounts;

    private final PaymentChannelAdapter channel;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int batchSize;

    private final String channelMode;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-payment-order-completion");
                        thread.setDaemon(true);
                        return thread;
                    });

    public PaymentOrderCompletionRunner(
            PaymentAccountService accounts,
            PaymentChannelAdapter channel,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.payment.order.completion.poll-interval-ms:2000}")
                    long intervalMillis,
            @Value("${framework.payment.order.completion.batch-size:50}") int batchSize,
            @Value("${framework.payment.channel.mode:local}") String channelMode) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.payment.order.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException(
                    "framework.payment.order.completion.batch-size must be 1..500");
        this.accounts = accounts;
        this.channel = channel;
        this.exclusiveHostStores = exclusiveHostStores;
        this.intervalMillis = intervalMillis;
        this.batchSize = batchSize;
        this.channelMode = PaymentChannelModes.require(channelMode);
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
            LOGGER.warn("Payment order completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!PaymentChannelModes.autoCompletes(channelMode)) return;
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (PaymentAccountAccess.Order order : accounts.listAcceptedOrders(batchSize)) {
            String owner = order.ownerAppCode();
            try {
                PaymentAccountAccess.Account account =
                        accounts.findActive(order.accountId(), owner)
                                .orElseThrow(
                                        () ->
                                                new IllegalStateException(
                                                        "Active account missing for order "
                                                                + order.orderId()));
                PaymentChannelAdapter.ChargeResult charged = channel.charge(order, account);
                accounts.markOrderCompleted(
                        order.orderId(), owner, order.revision(), charged.channelTradeId());
            } catch (RuntimeException exception) {
                try {
                    accounts.markOrderFailed(order.orderId(), owner, order.revision());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn(
                        "Payment order completion failed for {}: {}",
                        order.orderId(),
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
