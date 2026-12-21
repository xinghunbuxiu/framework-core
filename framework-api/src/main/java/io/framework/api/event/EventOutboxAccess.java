package io.framework.api.event;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 事件中心一等插件的持久 outbox、订阅与投递账本。
 *
 * <p>服务标识：{@code framework.event.outbox} / {@code 1.0.0}（ADR-0035/0042）。
 */
public interface EventOutboxAccess {

    record OutboxEvent(
        String eventId,
        String eventTypeId,
        String payloadJson,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Subscription(
        String subscriptionId,
        String eventTypeId,
        String consumerRef,
        String displayName,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Delivery(
        String deliveryId,
        String eventId,
        String subscriptionId,
        String consumerRef,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    OutboxEvent append(String eventId, String eventTypeId, String payloadJson);

    Optional<OutboxEvent> find(String eventId);

    List<OutboxEvent> listPending(int limit);

    OutboxEvent markDelivered(String eventId, long expectedRevision);

    OutboxEvent markFailed(String eventId, long expectedRevision);

    Subscription createSubscription(
        String subscriptionId,
        String eventTypeId,
        String consumerRef,
        String displayName
    );

    Subscription updateSubscription(
        String subscriptionId,
        String consumerRef,
        String displayName,
        long expectedRevision
    );

    Subscription disableSubscription(String subscriptionId, long expectedRevision);

    Optional<Subscription> findSubscription(String subscriptionId);

    List<Subscription> listSubscriptions(String eventTypeIdOrNull);

    List<Subscription> listActiveSubscriptions(String eventTypeId);

    Delivery recordDelivery(
        String deliveryId,
        String eventId,
        String subscriptionId,
        String consumerRef,
        String status
    );

    List<Delivery> listDeliveries(String eventId);
}
