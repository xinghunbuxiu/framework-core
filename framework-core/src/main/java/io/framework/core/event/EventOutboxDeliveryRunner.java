package io.framework.core.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.event.EventBusPublisher;
import io.framework.api.event.EventOutboxAccess;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 单实例 outbox 投递：总线 publish → 订阅扇出账本 → 标记 DELIVERED（ADR-0035/0040/0042/0068/0070）。
 * 仅在 {@code io.framework.event} ACTIVE（独占 SPI 已注册）时工作。
 */
@Component
public class EventOutboxDeliveryRunner {
    private static final Logger log = LoggerFactory.getLogger(EventOutboxDeliveryRunner.class);
    private static final String OWNER_PLUGIN_ID = "io.framework.event";
    private static final int MAX_ACTION_ID_LENGTH = 200;

    private final EventOutboxAccess outbox;
    private final EventBusPublisher bus;
    private final ExclusiveHostStoreSpiLifecycle exclusiveHostStores;
    private final EventGateInvoker gateInvoker;
    private final ObjectMapper mapper;
    private final long intervalMillis;
    private final int batchSize;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "framework-event-outbox");
            thread.setDaemon(true);
            return thread;
        });

    public EventOutboxDeliveryRunner(
        EventOutboxService outbox,
        EventBusPublisher bus,
        ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
        EventGateInvoker gateInvoker,
        ObjectMapper mapper,
        @Value("${framework.event.outbox.poll-interval-ms:2000}") long intervalMillis,
        @Value("${framework.event.outbox.batch-size:50}") int batchSize
    ) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException("framework.event.outbox.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.event.outbox.batch-size must be 1..500");
        this.outbox = outbox;
        this.bus = bus;
        this.exclusiveHostStores = exclusiveHostStores;
        this.gateInvoker = gateInvoker;
        this.mapper = mapper;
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
            log.warn("Event outbox drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID))
            return;
        for (EventOutboxAccess.OutboxEvent event : outbox.listPending(batchSize)) {
            try {
                bus.publish(event);
                fanOut(event);
                outbox.markDelivered(event.eventId(), event.revision());
            } catch (RuntimeException exception) {
                try {
                    outbox.markFailed(event.eventId(), event.revision());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                log.warn("Event outbox delivery failed for {}: {}", event.eventId(), exception.toString());
            }
        }
    }

    private void fanOut(EventOutboxAccess.OutboxEvent event) {
        for (EventOutboxAccess.Subscription subscription :
            outbox.listActiveSubscriptions(event.eventTypeId())) {
            String status = deliveryStatusFor(subscription.consumerRef(), event);
            outbox.recordDelivery(
                "dlv_" + UUID.randomUUID(),
                event.eventId(),
                subscription.subscriptionId(),
                subscription.consumerRef(),
                status);
        }
    }

    private String deliveryStatusFor(String consumerRef, EventOutboxAccess.OutboxEvent event) {
        EventConsumerRef.Scheme scheme = EventConsumerRef.schemeOf(consumerRef);
        return switch (scheme) {
            case GATE -> invokeGate(consumerRef, event);
            case LOG -> {
                log.info(
                    "Event consumerRef log: event={} type={} remainder={}",
                    event.eventId(),
                    event.eventTypeId(),
                    EventConsumerRef.remainder(consumerRef));
                yield EventCodes.STATUS_DELIVERED;
            }
            case NOOP, OPAQUE -> EventCodes.STATUS_DELIVERED;
        };
    }

    private String invokeGate(String consumerRef, EventOutboxAccess.OutboxEvent event) {
        String actionId = EventConsumerRef.remainder(consumerRef);
        if (actionId.isBlank() || actionId.length() > MAX_ACTION_ID_LENGTH) {
            log.warn(
                "Event consumerRef gate: invalid actionId event={} consumerRef={}",
                event.eventId(), consumerRef);
            return EventCodes.STATUS_FAILED;
        }
        try {
            JsonNode input = parsePayloadObject(event.payloadJson());
            gateInvoker.invoke(actionId, input, UUID.randomUUID());
            return EventCodes.STATUS_DELIVERED;
        } catch (RuntimeException exception) {
            log.warn(
                "Event consumerRef gate: invoke failed event={} action={} cause={}",
                event.eventId(), actionId, exception.toString());
            return EventCodes.STATUS_FAILED;
        }
    }

    private JsonNode parsePayloadObject(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank())
            return mapper.createObjectNode();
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
}
