package io.framework.api.event;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 事件中心一等插件的持久 outbox、订阅与投递账本。
 *
 * <p>服务标识：{@code framework.event.outbox} / {@code 1.0.0}（ADR-0035/0042/0129）。
 */
public interface EventOutboxAccess {
    String SERVICE_ID = "framework.event.outbox";
    String CONTRACT_VERSION = "1.0.0";

    record OutboxEvent(
            String eventId,
            String eventTypeId,
            String payloadJson,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record EventType(
            String eventTypeId,
            String displayName,
            int schemaVersion,
            String status,
            Integer retentionDays,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Subscription(
            String subscriptionId,
            String eventTypeId,
            String consumerRef,
            String displayName,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Delivery(
            String deliveryId,
            String eventId,
            String subscriptionId,
            String consumerRef,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    enum DeliveryClaimOutcome {
        /** 新插入 CLAIMED，调用方应执行副作用。 */
        CLAIMED,
        /** 已终态 DELIVERED，禁止重复副作用。 */
        ALREADY_DELIVERED,
        /** 先前 CLAIMED/FAILED，允许至少一次重试副作用。 */
        RETRY
    }

    record DeliveryClaim(DeliveryClaimOutcome outcome, Delivery delivery) {}

    default OutboxEvent append(String eventId, String eventTypeId, String payloadJson) {
        return append(eventId, eventTypeId, payloadJson, 1, null, null, null);
    }

    OutboxEvent append(
            String eventId,
            String eventTypeId,
            String payloadJson,
            int schemaVersion,
            String producerRef,
            OffsetDateTime occurredAt,
            String correlationId);

    Optional<OutboxEvent> find(String eventId);

    List<OutboxEvent> listPending(int limit);

    OutboxEvent markDelivered(String eventId, long expectedRevision);

    OutboxEvent markFailed(String eventId, long expectedRevision);

    /** 保持 PENDING，增加 attempt_count 并推迟 next_attempt_at（指数退避）。 超过最大次数时转为 FAILED。 */
    OutboxEvent scheduleRetryOrFail(
            String eventId, long expectedRevision, String error, int maxAttempts);

    /** 死信台：列出 outbox FAILED（ADR-0146）。 */
    List<FailedOutboxEvent> listFailed(int limit);

    /** 人工重放：FAILED → PENDING，清零 attempt_count，立即可再投递。 */
    OutboxEvent replayFailed(String eventId, long expectedRevision);

    record FailedOutboxEvent(
            String eventId,
            String eventTypeId,
            String payloadJson,
            String status,
            int attemptCount,
            String lastError,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    List<EventType> listEventTypes();

    Optional<EventType> findEventType(String eventTypeId);

    EventType registerEventType(
            String eventTypeId, String displayName, int schemaVersion, Integer retentionDays);

    Subscription createSubscription(
            String subscriptionId, String eventTypeId, String consumerRef, String displayName);

    Subscription updateSubscription(
            String subscriptionId, String consumerRef, String displayName, long expectedRevision);

    Subscription disableSubscription(String subscriptionId, long expectedRevision);

    Optional<Subscription> findSubscription(String subscriptionId);

    List<Subscription> listSubscriptions(String eventTypeIdOrNull);

    List<Subscription> listActiveSubscriptions(String eventTypeId);

    /** 先记账再副作用：按 (eventId, subscriptionId) 幂等 claim。 */
    DeliveryClaim claimDelivery(
            String deliveryId, String eventId, String subscriptionId, String consumerRef);

    Delivery completeDelivery(
            String deliveryId, long expectedRevision, String status, String lastErrorOrNull);

    Optional<Delivery> findDelivery(String eventId, String subscriptionId);

    /** 直接写入终态投递行；Runner 应使用 claim/complete。 */
    Delivery recordDelivery(
            String deliveryId,
            String eventId,
            String subscriptionId,
            String consumerRef,
            String status);

    List<Delivery> listDeliveries(String eventId);
}
