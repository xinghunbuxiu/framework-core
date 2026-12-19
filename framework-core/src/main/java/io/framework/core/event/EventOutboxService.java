package io.framework.core.event;

import io.framework.api.event.EventOutboxAccess;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 事件 outbox / 订阅 / 投递账本 Host 薄存储（插件域表，ADR-0035/0042）。
 */
@Service
public class EventOutboxService implements EventOutboxAccess {
    private static final Table<?> OUTBOX = DSL.table(DSL.name("fw_plugin_event_outbox"));
    private static final Field<String> EVENT_ID = DSL.field(DSL.name("event_id"), String.class);
    private static final Field<String> EVENT_TYPE_ID = DSL.field(DSL.name("event_type_id"), String.class);
    private static final Field<JSONB> PAYLOAD_JSON = DSL.field(DSL.name("payload_json"), JSONB.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> SUBSCRIPTION = DSL.table(DSL.name("fw_plugin_event_subscription"));
    private static final Field<String> SUBSCRIPTION_ID = DSL.field(DSL.name("subscription_id"), String.class);
    private static final Field<String> CONSUMER_REF = DSL.field(DSL.name("consumer_ref"), String.class);
    private static final Field<String> DISPLAY_NAME = DSL.field(DSL.name("display_name"), String.class);

    private static final Table<?> DELIVERY = DSL.table(DSL.name("fw_plugin_event_delivery"));
    private static final Field<String> DELIVERY_ID = DSL.field(DSL.name("delivery_id"), String.class);

    private final DSLContext dsl;

    public EventOutboxService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public OutboxEvent append(String eventId, String eventTypeId, String payloadJson) {
        String id = requireEventId(eventId);
        String type = requireEventTypeId(eventTypeId);
        String payload = requirePayload(payloadJson);
        if (dsl.fetchExists(dsl.selectOne().from(OUTBOX).where(EVENT_ID.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(OUTBOX)
            .set(EVENT_ID, id)
            .set(EVENT_TYPE_ID, type)
            .set(PAYLOAD_JSON, JSONB.valueOf(payload))
            .set(STATUS, EventCodes.STATUS_PENDING)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return find(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OutboxEvent> find(String eventId) {
        String id = requireEventId(eventId);
        return Optional.ofNullable(dsl.selectFrom(OUTBOX).where(EVENT_ID.eq(id)).fetchOne())
            .map(this::mapOutbox);
    }

    @Override
    @Transactional(readOnly = true)
    public List<OutboxEvent> listPending(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be between 1 and 500");
        return dsl.selectFrom(OUTBOX)
            .where(STATUS.eq(EventCodes.STATUS_PENDING))
            .orderBy(CREATED_AT.asc())
            .limit(limit)
            .fetch(this::mapOutbox);
    }

    @Override
    @Transactional
    public OutboxEvent markDelivered(String eventId, long expectedRevision) {
        return transitionOutbox(eventId, expectedRevision,
            EventCodes.STATUS_PENDING, EventCodes.STATUS_DELIVERED);
    }

    @Override
    @Transactional
    public OutboxEvent markFailed(String eventId, long expectedRevision) {
        return transitionOutbox(eventId, expectedRevision,
            EventCodes.STATUS_PENDING, EventCodes.STATUS_FAILED);
    }

    @Override
    @Transactional
    public Subscription createSubscription(
        String subscriptionId,
        String eventTypeId,
        String consumerRef,
        String displayName
    ) {
        String id = requireSubscriptionId(subscriptionId);
        String type = requireEventTypeId(eventTypeId);
        String consumer = requireConsumerRef(consumerRef);
        String name = requireDisplayName(displayName);
        if (dsl.fetchExists(dsl.selectOne().from(SUBSCRIPTION).where(SUBSCRIPTION_ID.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Subscription already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(SUBSCRIPTION)
            .set(SUBSCRIPTION_ID, id)
            .set(EVENT_TYPE_ID, type)
            .set(CONSUMER_REF, consumer)
            .set(DISPLAY_NAME, name)
            .set(STATUS, EventCodes.SUBSCRIPTION_ACTIVE)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return findSubscription(id).orElseThrow();
    }

    @Override
    @Transactional
    public Subscription updateSubscription(
        String subscriptionId,
        String consumerRef,
        String displayName,
        long expectedRevision
    ) {
        String id = requireSubscriptionId(subscriptionId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String consumer = requireConsumerRef(consumerRef);
        String name = requireDisplayName(displayName);
        int updated = dsl.update(SUBSCRIPTION)
            .set(CONSUMER_REF, consumer)
            .set(DISPLAY_NAME, name)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(SUBSCRIPTION_ID.eq(id)
                .and(STATUS.eq(EventCodes.SUBSCRIPTION_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Subscription revision conflict");
        return findSubscription(id).orElseThrow();
    }

    @Override
    @Transactional
    public Subscription disableSubscription(String subscriptionId, long expectedRevision) {
        String id = requireSubscriptionId(subscriptionId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(SUBSCRIPTION)
            .set(STATUS, EventCodes.SUBSCRIPTION_DISABLED)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(SUBSCRIPTION_ID.eq(id)
                .and(STATUS.eq(EventCodes.SUBSCRIPTION_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Subscription revision conflict");
        return findSubscription(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Subscription> findSubscription(String subscriptionId) {
        String id = requireSubscriptionId(subscriptionId);
        return Optional.ofNullable(dsl.selectFrom(SUBSCRIPTION).where(SUBSCRIPTION_ID.eq(id)).fetchOne())
            .map(this::mapSubscription);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Subscription> listSubscriptions(String eventTypeIdOrNull) {
        var query = dsl.selectFrom(SUBSCRIPTION);
        if (eventTypeIdOrNull != null && !eventTypeIdOrNull.isBlank()) {
            return query.where(EVENT_TYPE_ID.eq(requireEventTypeId(eventTypeIdOrNull)))
                .orderBy(CREATED_AT.asc())
                .fetch(this::mapSubscription);
        }
        return query.orderBy(CREATED_AT.asc()).fetch(this::mapSubscription);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Subscription> listActiveSubscriptions(String eventTypeId) {
        String type = requireEventTypeId(eventTypeId);
        return dsl.selectFrom(SUBSCRIPTION)
            .where(EVENT_TYPE_ID.eq(type).and(STATUS.eq(EventCodes.SUBSCRIPTION_ACTIVE)))
            .orderBy(CREATED_AT.asc())
            .fetch(this::mapSubscription);
    }

    @Override
    @Transactional
    public Delivery recordDelivery(
        String deliveryId,
        String eventId,
        String subscriptionId,
        String consumerRef,
        String status
    ) {
        String id = requireDeliveryId(deliveryId);
        String event = requireEventId(eventId);
        String sub = requireSubscriptionId(subscriptionId);
        String consumer = requireConsumerRef(consumerRef);
        String deliveryStatus = requireDeliveryStatus(status);
        if (dsl.fetchExists(dsl.selectOne().from(DELIVERY)
            .where(EVENT_ID.eq(event).and(SUBSCRIPTION_ID.eq(sub)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Delivery already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(DELIVERY)
            .set(DELIVERY_ID, id)
            .set(EVENT_ID, event)
            .set(SUBSCRIPTION_ID, sub)
            .set(CONSUMER_REF, consumer)
            .set(STATUS, deliveryStatus)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return listDeliveries(event).stream()
            .filter(row -> row.deliveryId().equals(id))
            .findFirst()
            .orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Delivery> listDeliveries(String eventId) {
        String id = requireEventId(eventId);
        return dsl.selectFrom(DELIVERY)
            .where(EVENT_ID.eq(id))
            .orderBy(CREATED_AT.asc())
            .fetch(this::mapDelivery);
    }

    private OutboxEvent transitionOutbox(String eventId, long expectedRevision,
                                         String fromStatus, String toStatus) {
        String id = requireEventId(eventId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(OUTBOX)
            .set(STATUS, toStatus)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(EVENT_ID.eq(id)
                .and(STATUS.eq(fromStatus))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event outbox revision conflict");
        return find(id).orElseThrow();
    }

    private OutboxEvent mapOutbox(Record row) {
        JSONB payload = row.get(PAYLOAD_JSON);
        return new OutboxEvent(
            row.get(EVENT_ID),
            row.get(EVENT_TYPE_ID),
            payload == null ? "{}" : payload.data(),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private Subscription mapSubscription(Record row) {
        return new Subscription(
            row.get(SUBSCRIPTION_ID),
            row.get(EVENT_TYPE_ID),
            row.get(CONSUMER_REF),
            row.get(DISPLAY_NAME),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private Delivery mapDelivery(Record row) {
        return new Delivery(
            row.get(DELIVERY_ID),
            row.get(EVENT_ID),
            row.get(SUBSCRIPTION_ID),
            row.get(CONSUMER_REF),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private static String requireEventId(String eventId) {
        if (eventId == null || eventId.isBlank() || eventId.length() > 64)
            throw new IllegalArgumentException("eventId is required (max 64)");
        return eventId.trim();
    }

    private static String requireEventTypeId(String eventTypeId) {
        if (eventTypeId == null || eventTypeId.isBlank() || eventTypeId.length() > 200)
            throw new IllegalArgumentException("eventTypeId is required (max 200)");
        return eventTypeId.trim();
    }

    private static String requirePayload(String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank())
            throw new IllegalArgumentException("payloadJson is required");
        if (payloadJson.length() > 1_048_576)
            throw new IllegalArgumentException("payloadJson exceeds 1MiB");
        return payloadJson;
    }

    private static String requireSubscriptionId(String subscriptionId) {
        if (subscriptionId == null || subscriptionId.isBlank() || subscriptionId.length() > 128)
            throw new IllegalArgumentException("subscriptionId is required (max 128)");
        return subscriptionId.trim();
    }

    private static String requireConsumerRef(String consumerRef) {
        if (consumerRef == null || consumerRef.isBlank() || consumerRef.length() > 200)
            throw new IllegalArgumentException("consumerRef is required (max 200)");
        return consumerRef.trim();
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank() || displayName.length() > 200)
            throw new IllegalArgumentException("displayName is required (max 200)");
        return displayName.trim();
    }

    private static String requireDeliveryId(String deliveryId) {
        if (deliveryId == null || deliveryId.isBlank() || deliveryId.length() > 64)
            throw new IllegalArgumentException("deliveryId is required (max 64)");
        return deliveryId.trim();
    }

    private static String requireDeliveryStatus(String status) {
        if (EventCodes.STATUS_DELIVERED.equals(status) || EventCodes.STATUS_FAILED.equals(status))
            return status;
        throw new IllegalArgumentException("delivery status must be DELIVERED or FAILED");
    }
}
