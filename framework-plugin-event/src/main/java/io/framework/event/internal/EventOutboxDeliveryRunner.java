package io.framework.event.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.event.EventBusPublisher;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.gate.ServiceActionInvoker;
import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import jakarta.annotation.PreDestroy;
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
 * 单实例 outbox 投递：总线 publish → claim-before-invoke 扇出 → 标记 DELIVERED（ADR-0035/0042/0070/0129）。 仅在
 * {@code io.framework.event} ACTIVE（独占 SPI 已注册）时工作。 语义：至少一次；已 DELIVERED 的 (eventId, subscriptionId)
 * 不会重复副作用。
 */
@Component
public class EventOutboxDeliveryRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(EventOutboxDeliveryRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.event";

    private static final int MAX_ACTION_ID_LENGTH = 200;

    private final EventOutboxAccess outbox;

    private final EventBusPublisher bus;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final ServiceActionInvoker gateInvoker;

    private final ObjectMapper mapper;

    private final long intervalMillis;

    private final int batchSize;

    private final int maxAttempts;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-event-outbox");
                        thread.setDaemon(true);
                        return thread;
                    });

    public EventOutboxDeliveryRunner(
            EventOutboxService outbox,
            EventBusPublisher bus,
            PluginRuntimeAccess exclusiveHostStores,
            ServiceActionInvoker gateInvoker,
            ObjectMapper mapper,
            @Value("${framework.event.outbox.poll-interval-ms:2000}") long intervalMillis,
            @Value("${framework.event.outbox.batch-size:50}") int batchSize,
            @Value("${framework.event.outbox.max-attempts:5}") int maxAttempts) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.event.outbox.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.event.outbox.batch-size must be 1..500");
        if (maxAttempts < 1 || maxAttempts > 50)
            throw new IllegalArgumentException("framework.event.outbox.max-attempts must be 1..50");
        this.outbox = outbox;
        this.bus = bus;
        this.exclusiveHostStores = exclusiveHostStores;
        this.gateInvoker = gateInvoker;
        this.mapper = mapper;
        this.intervalMillis = intervalMillis;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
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
            LOGGER.warn("Event outbox drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (EventOutboxAccess.OutboxEvent event : outbox.listPending(batchSize)) {
            try {
                bus.publish(event);
                fanOut(event);
                outbox.markDelivered(event.eventId(), event.revision());
            } catch (RuntimeException exception) {
                try {
                    outbox.scheduleRetryOrFail(
                            event.eventId(), event.revision(), exception.toString(), maxAttempts);
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn(
                        "Event outbox delivery failed for {}: {}",
                        event.eventId(),
                        exception.toString());
            }
        }
    }

    private void fanOut(EventOutboxAccess.OutboxEvent event) {
        for (EventOutboxAccess.Subscription subscription :
                outbox.listActiveSubscriptions(event.eventTypeId())) {
            EventOutboxAccess.DeliveryClaim claim =
                    outbox.claimDelivery(
                            "dlv_" + UUID.randomUUID(),
                            event.eventId(),
                            subscription.subscriptionId(),
                            subscription.consumerRef());
            if (claim.outcome() == EventOutboxAccess.DeliveryClaimOutcome.ALREADY_DELIVERED)
                continue;
            DeliveryAttempt attempt = deliveryAttempt(subscription.consumerRef(), event);
            outbox.completeDelivery(
                    claim.delivery().deliveryId(),
                    claim.delivery().revision(),
                    attempt.status(),
                    attempt.error());
        }
    }

    private DeliveryAttempt deliveryAttempt(
            String consumerRef, EventOutboxAccess.OutboxEvent event) {
        EventConsumerRef.Scheme scheme = EventConsumerRef.schemeOf(consumerRef);
        return switch (scheme) {
            case GATE -> invokeGate(consumerRef, event);
            case LOG -> {
                LOGGER.info(
                        "Event consumerRef log: event={} type={} remainder={}",
                        event.eventId(),
                        event.eventTypeId(),
                        EventConsumerRef.remainder(consumerRef));
                yield new DeliveryAttempt(EventCodes.STATUS_DELIVERED, null);
            }
            case NOOP, OPAQUE -> new DeliveryAttempt(EventCodes.STATUS_DELIVERED, null);
        };
    }

    private DeliveryAttempt invokeGate(String consumerRef, EventOutboxAccess.OutboxEvent event) {
        String actionId = EventConsumerRef.remainder(consumerRef);
        if (actionId.isBlank() || actionId.length() > MAX_ACTION_ID_LENGTH) {
            LOGGER.warn(
                    "Event consumerRef gate: invalid actionId event={} consumerRef={}",
                    event.eventId(),
                    consumerRef);
            return new DeliveryAttempt(EventCodes.STATUS_FAILED, "invalid gate actionId");
        }
        try {
            JsonNode input = parsePayloadObject(event.payloadJson());
            gateInvoker.invoke(actionId, input, UUID.randomUUID());
            return new DeliveryAttempt(EventCodes.STATUS_DELIVERED, null);
        } catch (RuntimeException exception) {
            LOGGER.warn(
                    "Event consumerRef gate: invoke failed event={} action={} cause={}",
                    event.eventId(),
                    actionId,
                    exception.toString());
            return new DeliveryAttempt(EventCodes.STATUS_FAILED, exception.toString());
        }
    }

    private JsonNode parsePayloadObject(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) return mapper.createObjectNode();
        try {
            JsonNode node = mapper.readTree(payloadJson);
            if (node == null || !node.isObject())
                throw new IllegalArgumentException("event payload must be a JSON object");
            return node;
        } catch (RuntimeException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalArgumentException("event payload is not valid JSON", exception);
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    private record DeliveryAttempt(String status, String error) {}

    @Override
    public java.util.Collection<java.util.concurrent.ExecutorService> executors() {
        return java.util.List.of(executor);
    }
}
