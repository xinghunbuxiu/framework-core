package io.framework.event.internal;

import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.event.EventOutboxAccess;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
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

/**
 * 事件 outbox / 类型目录 / 订阅 / 投递账本 Host 薄存储（ADR-0035/0042/0129/0146）。
 *
 * <p>PLATFORM_SHARED：全局 PK，不按 {@code owner_app_code} 行隔离（ADR-0168）。
 */
@Service
public class EventOutboxService implements EventOutboxAccess {
    private static final Table<?> OUTBOX = DSL.table(DSL.name("fw_plugin_event_outbox"));
    private static final Field<String> EVENT_ID = DSL.field(DSL.name("event_id"), String.class);
    private static final Field<String> EVENT_TYPE_ID =
            DSL.field(DSL.name("event_type_id"), String.class);
    private static final Field<JSONB> PAYLOAD_JSON =
            DSL.field(DSL.name("payload_json"), JSONB.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<Integer> SCHEMA_VERSION =
            DSL.field(DSL.name("schema_version"), Integer.class);
    private static final Field<String> PRODUCER_REF =
            DSL.field(DSL.name("producer_ref"), String.class);
    private static final Field<OffsetDateTime> OCCURRED_AT =
            DSL.field(DSL.name("occurred_at"), OffsetDateTime.class);
    private static final Field<String> CORRELATION_ID =
            DSL.field(DSL.name("correlation_id"), String.class);
    private static final Field<Integer> ATTEMPT_COUNT =
            DSL.field(DSL.name("attempt_count"), Integer.class);
    private static final Field<OffsetDateTime> NEXT_ATTEMPT_AT =
            DSL.field(DSL.name("next_attempt_at"), OffsetDateTime.class);
    private static final Field<String> LAST_ERROR = DSL.field(DSL.name("last_error"), String.class);
    private static final Field<OffsetDateTime> CREATED_AT =
            DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
            DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> EVENT_TYPE = DSL.table(DSL.name("fw_plugin_event_type"));
    private static final Field<String> DISPLAY_NAME =
            DSL.field(DSL.name("display_name"), String.class);
    private static final Field<Integer> RETENTION_DAYS =
            DSL.field(DSL.name("retention_days"), Integer.class);

    private static final Table<?> SUBSCRIPTION =
            DSL.table(DSL.name("fw_plugin_event_subscription"));
    private static final Field<String> SUBSCRIPTION_ID =
            DSL.field(DSL.name("subscription_id"), String.class);
    private static final Field<String> CONSUMER_REF =
            DSL.field(DSL.name("consumer_ref"), String.class);

    private static final Table<?> DELIVERY = DSL.table(DSL.name("fw_plugin_event_delivery"));
    private static final Field<String> DELIVERY_ID =
            DSL.field(DSL.name("delivery_id"), String.class);

    private final DSLContext dsl;

    public EventOutboxService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public OutboxEvent append(
            String eventId,
            String eventTypeId,
            String payloadJson,
            int schemaVersion,
            String producerRef,
            OffsetDateTime occurredAt,
            String correlationId) {
        String id = requireEventId(eventId);
        String type = requireEventTypeId(eventTypeId);
        requireActiveEventType(type);
        String payload = requirePayload(payloadJson);
        if (schemaVersion < 1) throw new IllegalArgumentException("schemaVersion must be >= 1");
        if (dsl.fetchExists(dsl.selectOne().from(OUTBOX).where(EVENT_ID.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Event already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(OUTBOX)
                .set(EVENT_ID, id)
                .set(EVENT_TYPE_ID, type)
                .set(PAYLOAD_JSON, JSONB.valueOf(payload))
                .set(STATUS, EventCodes.STATUS_PENDING)
                .set(REVISION, 1L)
                .set(SCHEMA_VERSION, schemaVersion)
                .set(PRODUCER_REF, blankToNull(producerRef))
                .set(OCCURRED_AT, occurredAt == null ? now : occurredAt)
                .set(CORRELATION_ID, blankToNull(correlationId))
                .set(ATTEMPT_COUNT, 0)
                .set(NEXT_ATTEMPT_AT, now)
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
        OffsetDateTime now = OffsetDateTime.now();
        return dsl.selectFrom(OUTBOX)
                .where(STATUS.eq(EventCodes.STATUS_PENDING).and(NEXT_ATTEMPT_AT.le(now)))
                .orderBy(NEXT_ATTEMPT_AT.asc(), CREATED_AT.asc())
                .limit(limit)
                .fetch(this::mapOutbox);
    }

    @Override
    @Transactional
    public OutboxEvent markDelivered(String eventId, long expectedRevision) {
        return transitionOutbox(
                eventId, expectedRevision, EventCodes.STATUS_PENDING, EventCodes.STATUS_DELIVERED);
    }

    @Override
    @Transactional
    public OutboxEvent markFailed(String eventId, long expectedRevision) {
        return transitionOutbox(
                eventId, expectedRevision, EventCodes.STATUS_PENDING, EventCodes.STATUS_FAILED);
    }

    @Override
    @Transactional
    public OutboxEvent scheduleRetryOrFail(
            String eventId, long expectedRevision, String error, int maxAttempts) {
        String id = requireEventId(eventId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (maxAttempts < 1) throw new IllegalArgumentException("maxAttempts must be >= 1");
        Record row =
                dsl.selectFrom(OUTBOX)
                        .where(
                                EVENT_ID.eq(id)
                                        .and(STATUS.eq(EventCodes.STATUS_PENDING))
                                        .and(REVISION.eq(expectedRevision)))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Event outbox revision conflict");
        int attempts = row.get(ATTEMPT_COUNT) == null ? 0 : row.get(ATTEMPT_COUNT);
        int nextAttempts = attempts + 1;
        String truncatedError = truncateError(error);
        if (nextAttempts >= maxAttempts) {
            int updated =
                    dsl.update(OUTBOX)
                            .set(STATUS, EventCodes.STATUS_FAILED)
                            .set(ATTEMPT_COUNT, nextAttempts)
                            .set(LAST_ERROR, truncatedError)
                            .set(REVISION, expectedRevision + 1)
                            .set(UPDATED_AT, currentOffsetDateTime())
                            .where(
                                    EVENT_ID.eq(id)
                                            .and(STATUS.eq(EventCodes.STATUS_PENDING))
                                            .and(REVISION.eq(expectedRevision)))
                            .execute();
            if (updated != 1)
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Event outbox revision conflict");
            return find(id).orElseThrow();
        }
        long delaySeconds = Math.min(300, 1L << Math.min(8, nextAttempts));
        OffsetDateTime nextAt = OffsetDateTime.now().plusSeconds(delaySeconds);
        int updated =
                dsl.update(OUTBOX)
                        .set(ATTEMPT_COUNT, nextAttempts)
                        .set(NEXT_ATTEMPT_AT, nextAt)
                        .set(LAST_ERROR, truncatedError)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                EVENT_ID.eq(id)
                                        .and(STATUS.eq(EventCodes.STATUS_PENDING))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Event outbox revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<FailedOutboxEvent> listFailed(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be between 1 and 500");
        return dsl.selectFrom(OUTBOX)
                .where(STATUS.eq(EventCodes.STATUS_FAILED))
                .orderBy(UPDATED_AT.desc(), CREATED_AT.desc())
                .limit(limit)
                .fetch(this::mapFailedOutbox);
    }

    @Override
    @Transactional
    public OutboxEvent replayFailed(String eventId, long expectedRevision) {
        String id = requireEventId(eventId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        OffsetDateTime now = OffsetDateTime.now();
        int updated =
                dsl.update(OUTBOX)
                        .set(STATUS, EventCodes.STATUS_PENDING)
                        .set(ATTEMPT_COUNT, 0)
                        .set(NEXT_ATTEMPT_AT, now)
                        .set(LAST_ERROR, (String) null)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, now)
                        .where(
                                EVENT_ID.eq(id)
                                        .and(STATUS.eq(EventCodes.STATUS_FAILED))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Event outbox revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<EventType> listEventTypes() {
        return dsl.selectFrom(EVENT_TYPE).orderBy(EVENT_TYPE_ID.asc()).fetch(this::mapEventType);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<EventType> findEventType(String eventTypeId) {
        String type = requireEventTypeId(eventTypeId);
        return Optional.ofNullable(
                        dsl.selectFrom(EVENT_TYPE).where(EVENT_TYPE_ID.eq(type)).fetchOne())
                .map(this::mapEventType);
    }

    @Override
    @Transactional
    public EventType registerEventType(
            String eventTypeId, String displayName, int schemaVersion, Integer retentionDays) {
        String type = requireEventTypeId(eventTypeId);
        String name = requireDisplayName(displayName);
        if (schemaVersion < 1) throw new IllegalArgumentException("schemaVersion must be >= 1");
        if (retentionDays != null && retentionDays < 1)
            throw new IllegalArgumentException("retentionDays must be >= 1 when set");
        OffsetDateTime now = OffsetDateTime.now();
        int upserted =
                dsl.insertInto(EVENT_TYPE)
                        .set(EVENT_TYPE_ID, type)
                        .set(DISPLAY_NAME, name)
                        .set(SCHEMA_VERSION, schemaVersion)
                        .set(STATUS, EventCodes.TYPE_ACTIVE)
                        .set(RETENTION_DAYS, retentionDays)
                        .set(CREATED_AT, now)
                        .set(UPDATED_AT, now)
                        .onConflict(EVENT_TYPE_ID)
                        .doUpdate()
                        .set(DISPLAY_NAME, name)
                        .set(SCHEMA_VERSION, schemaVersion)
                        .set(STATUS, EventCodes.TYPE_ACTIVE)
                        .set(RETENTION_DAYS, retentionDays)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .execute();
        if (upserted < 1)
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR, "Event type write failed");
        return findEventType(type).orElseThrow();
    }

    @Override
    @Transactional
    public Subscription createSubscription(
            String subscriptionId, String eventTypeId, String consumerRef, String displayName) {
        String id = requireSubscriptionId(subscriptionId);
        String type = requireEventTypeId(eventTypeId);
        requireActiveEventType(type);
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
            String subscriptionId, String consumerRef, String displayName, long expectedRevision) {
        String id = requireSubscriptionId(subscriptionId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String consumer = requireConsumerRef(consumerRef);
        String name = requireDisplayName(displayName);
        int updated =
                dsl.update(SUBSCRIPTION)
                        .set(CONSUMER_REF, consumer)
                        .set(DISPLAY_NAME, name)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                SUBSCRIPTION_ID
                                        .eq(id)
                                        .and(STATUS.eq(EventCodes.SUBSCRIPTION_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Subscription revision conflict");
        return findSubscription(id).orElseThrow();
    }

    @Override
    @Transactional
    public Subscription disableSubscription(String subscriptionId, long expectedRevision) {
        String id = requireSubscriptionId(subscriptionId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(SUBSCRIPTION)
                        .set(STATUS, EventCodes.SUBSCRIPTION_DISABLED)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                SUBSCRIPTION_ID
                                        .eq(id)
                                        .and(STATUS.eq(EventCodes.SUBSCRIPTION_ACTIVE))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Subscription revision conflict");
        return findSubscription(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Subscription> findSubscription(String subscriptionId) {
        String id = requireSubscriptionId(subscriptionId);
        return Optional.ofNullable(
                        dsl.selectFrom(SUBSCRIPTION).where(SUBSCRIPTION_ID.eq(id)).fetchOne())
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
    public DeliveryClaim claimDelivery(
            String deliveryId, String eventId, String subscriptionId, String consumerRef) {
        String event = requireEventId(eventId);
        String sub = requireSubscriptionId(subscriptionId);
        String consumer = requireConsumerRef(consumerRef);
        Optional<Delivery> existing = findDelivery(event, sub);
        if (existing.isPresent()) {
            Delivery delivery = existing.get();
            if (EventCodes.STATUS_DELIVERED.equals(delivery.status()))
                return new DeliveryClaim(DeliveryClaimOutcome.ALREADY_DELIVERED, delivery);
            int bumped =
                    dsl.update(DELIVERY)
                            .set(ATTEMPT_COUNT, ATTEMPT_COUNT.plus(1))
                            .set(STATUS, EventCodes.STATUS_CLAIMED)
                            .set(CONSUMER_REF, consumer)
                            .set(REVISION, delivery.revision() + 1)
                            .set(UPDATED_AT, currentOffsetDateTime())
                            .where(
                                    DELIVERY_ID
                                            .eq(delivery.deliveryId())
                                            .and(REVISION.eq(delivery.revision())))
                            .execute();
            if (bumped != 1)
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Delivery revision conflict");
            Delivery refreshed = findDelivery(event, sub).orElseThrow();
            return new DeliveryClaim(DeliveryClaimOutcome.RETRY, refreshed);
        }
        String id = requireDeliveryId(deliveryId);
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(DELIVERY)
                .set(DELIVERY_ID, id)
                .set(EVENT_ID, event)
                .set(SUBSCRIPTION_ID, sub)
                .set(CONSUMER_REF, consumer)
                .set(STATUS, EventCodes.STATUS_CLAIMED)
                .set(ATTEMPT_COUNT, 1)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        Delivery created = findDelivery(event, sub).orElseThrow();
        return new DeliveryClaim(DeliveryClaimOutcome.CLAIMED, created);
    }

    @Override
    @Transactional
    public Delivery completeDelivery(
            String deliveryId, long expectedRevision, String status, String lastErrorOrNull) {
        String id = requireDeliveryId(deliveryId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String terminal = requireTerminalDeliveryStatus(status);
        int updated =
                dsl.update(DELIVERY)
                        .set(STATUS, terminal)
                        .set(LAST_ERROR, truncateError(lastErrorOrNull))
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                DELIVERY_ID
                                        .eq(id)
                                        .and(STATUS.eq(EventCodes.STATUS_CLAIMED))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Delivery revision conflict");
        return Optional.ofNullable(dsl.selectFrom(DELIVERY).where(DELIVERY_ID.eq(id)).fetchOne())
                .map(this::mapDelivery)
                .orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Delivery> findDelivery(String eventId, String subscriptionId) {
        String event = requireEventId(eventId);
        String sub = requireSubscriptionId(subscriptionId);
        return Optional.ofNullable(
                        dsl.selectFrom(DELIVERY)
                                .where(EVENT_ID.eq(event).and(SUBSCRIPTION_ID.eq(sub)))
                                .fetchOne())
                .map(this::mapDelivery);
    }

    @Override
    @Transactional
    public Delivery recordDelivery(
            String deliveryId,
            String eventId,
            String subscriptionId,
            String consumerRef,
            String status) {
        String id = requireDeliveryId(deliveryId);
        String event = requireEventId(eventId);
        String sub = requireSubscriptionId(subscriptionId);
        String consumer = requireConsumerRef(consumerRef);
        String deliveryStatus = requireTerminalDeliveryStatus(status);
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(DELIVERY)
                        .where(EVENT_ID.eq(event).and(SUBSCRIPTION_ID.eq(sub)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Delivery already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(DELIVERY)
                .set(DELIVERY_ID, id)
                .set(EVENT_ID, event)
                .set(SUBSCRIPTION_ID, sub)
                .set(CONSUMER_REF, consumer)
                .set(STATUS, deliveryStatus)
                .set(ATTEMPT_COUNT, 1)
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        return findDelivery(event, sub).orElseThrow();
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

    private void requireActiveEventType(String eventTypeId) {
        Record row = dsl.selectFrom(EVENT_TYPE).where(EVENT_TYPE_ID.eq(eventTypeId)).fetchOne();
        if (row == null) throw new IllegalArgumentException("Unknown eventTypeId");
        if (!EventCodes.TYPE_ACTIVE.equals(row.get(STATUS)))
            throw new IllegalArgumentException("eventTypeId is not ACTIVE");
    }

    private OutboxEvent transitionOutbox(
            String eventId, long expectedRevision, String fromStatus, String toStatus) {
        String id = requireEventId(eventId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(OUTBOX)
                        .set(STATUS, toStatus)
                        .set(REVISION, expectedRevision + 1)
                        .set(UPDATED_AT, currentOffsetDateTime())
                        .where(
                                EVENT_ID.eq(id)
                                        .and(STATUS.eq(fromStatus))
                                        .and(REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Event outbox revision conflict");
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

    private FailedOutboxEvent mapFailedOutbox(Record row) {
        JSONB payload = row.get(PAYLOAD_JSON);
        Integer attempts = row.get(ATTEMPT_COUNT);
        return new FailedOutboxEvent(
                row.get(EVENT_ID),
                row.get(EVENT_TYPE_ID),
                payload == null ? "{}" : payload.data(),
                row.get(STATUS),
                attempts == null ? 0 : attempts,
                row.get(LAST_ERROR),
                row.get(REVISION),
                row.get(CREATED_AT),
                row.get(UPDATED_AT));
    }

    private EventType mapEventType(Record row) {
        return new EventType(
                row.get(EVENT_TYPE_ID),
                row.get(DISPLAY_NAME),
                row.get(SCHEMA_VERSION) == null ? 1 : row.get(SCHEMA_VERSION),
                row.get(STATUS),
                row.get(RETENTION_DAYS),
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

    private static String requireTerminalDeliveryStatus(String status) {
        if (EventCodes.STATUS_DELIVERED.equals(status) || EventCodes.STATUS_FAILED.equals(status))
            return status;
        throw new IllegalArgumentException("delivery status must be DELIVERED or FAILED");
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncateError(String error) {
        if (error == null || error.isBlank()) return null;
        String trimmed = error.trim();
        return trimmed.length() <= 1000 ? trimmed : trimmed.substring(0, 1000);
    }
}
