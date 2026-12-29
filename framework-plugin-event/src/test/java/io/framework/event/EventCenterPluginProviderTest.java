package io.framework.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EventCenterPluginProviderTest {
    private final EventCenterPluginProvider provider = new EventCenterPluginProvider();
    private final InMemoryOutbox outbox = new InMemoryOutbox();
    private final PluginContext context =
            new PluginContext() {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T service(String serviceId, Class<T> serviceContract) {
                    if (EventCenterPluginProvider.SERVICE_OUTBOX.equals(serviceId))
                        return (T) outbox;
                    throw new IllegalStateException("unexpected " + serviceId);
                }

                @Override
                public Map<String, String> configuration() {
                    return Map.of();
                }
            };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @BeforeEach
    void seedPingType() {
        outbox.registerEventType(
                EventCenterPluginProvider.TYPE_FRAMEWORK_PING, "Framework ping", 1, null);
    }

    @Test
    void contributesCatalogNode() {
        Map<String, NodeContribution> byKey =
                provider.contribute(context).stream()
                        .collect(
                                Collectors.toMap(
                                        NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        assertTrue(
                byKey.get(EventCenterPluginProvider.CATALOG_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(EventCenterPluginProvider.ACTION_PUBLISH));
        assertTrue(
                byKey.get(EventCenterPluginProvider.CATALOG_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(EventCenterPluginProvider.ACTION_TYPE_REGISTER));
        assertTrue(
                byKey.get(EventCenterPluginProvider.CATALOG_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(EventCenterPluginProvider.ACTION_SUBSCRIPTION_CREATE));
        assertTrue(
                byKey.get(EventCenterPluginProvider.CATALOG_CONTRIBUTION_KEY)
                        .handlers()
                        .containsKey(EventCenterPluginProvider.ACTION_DELIVERY_LIST));
    }

    @Test
    void publishesKnownTypeIntoDurableOutbox() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var listed =
                handlers.get(EventCenterPluginProvider.ACTION_TYPE_LIST)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());
        assertEquals(
                EventCenterPluginProvider.TYPE_FRAMEWORK_PING,
                listed.path("items").get(0).path("eventTypeId").asText());

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        handlers.get(EventCenterPluginProvider.ACTION_PUBLISH)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("eventTypeId", "any.type"),
                                        auth));

        var published =
                handlers.get(EventCenterPluginProvider.ACTION_PUBLISH)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put(
                                                "eventTypeId",
                                                EventCenterPluginProvider.TYPE_FRAMEWORK_PING)
                                        .put("producerRef", "test.producer")
                                        .put("correlationId", "corr_1")
                                        .set(
                                                "payload",
                                                JsonNodeFactory.instance.objectNode().put("n", 1)),
                                auth);
        assertTrue(published.path("accepted").asBoolean());
        assertEquals("PENDING", published.path("status").asText());

        var stored =
                handlers.get(EventCenterPluginProvider.ACTION_OUTBOX_GET)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventId", published.path("eventId").asText()),
                                auth);
        assertTrue(stored.path("found").asBoolean());
        assertFalse(stored.path("payloadJson").asText().isBlank());
    }

    @Test
    void registersAdditionalEventTypeAndAllowsPublish() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var registered =
                handlers.get(EventCenterPluginProvider.ACTION_TYPE_REGISTER)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventTypeId", "app.order.created")
                                        .put("displayName", "Order created")
                                        .put("schemaVersion", 1),
                                auth);
        assertEquals("app.order.created", registered.path("eventTypeId").asText());
        assertEquals("ACTIVE", registered.path("status").asText());

        var published =
                handlers.get(EventCenterPluginProvider.ACTION_PUBLISH)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventTypeId", "app.order.created")
                                        .set("payload", JsonNodeFactory.instance.objectNode()),
                                auth);
        assertTrue(published.path("accepted").asBoolean());
    }

    @Test
    void createsListsUpdatesAndDisablesSubscription() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created =
                handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_CREATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("subscriptionId", "sub_ping")
                                        .put(
                                                "eventTypeId",
                                                EventCenterPluginProvider.TYPE_FRAMEWORK_PING)
                                        .put("consumerRef", "opaque:consumer-a")
                                        .put("displayName", "Ping consumer"),
                                auth);
        assertEquals("sub_ping", created.path("subscriptionId").asText());
        assertEquals("ACTIVE", created.path("status").asText());

        assertThrows(
                IllegalArgumentException.class,
                () ->
                        handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_CREATE)
                                .handle(
                                        JsonNodeFactory.instance
                                                .objectNode()
                                                .put("eventTypeId", "unknown.type")
                                                .put("consumerRef", "x")
                                                .put("displayName", "bad"),
                                        auth));

        var listed =
                handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_LIST)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put(
                                                "eventTypeId",
                                                EventCenterPluginProvider.TYPE_FRAMEWORK_PING),
                                auth);
        assertEquals(1, listed.path("items").size());

        var updated =
                handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_UPDATE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("subscriptionId", "sub_ping")
                                        .put("consumerRef", "gate:messaging.message.send")
                                        .put("displayName", "Ping gate")
                                        .put("expectedRevision", 1),
                                auth);
        assertEquals(2, updated.path("revision").asLong());

        var disabled =
                handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_DISABLE)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("subscriptionId", "sub_ping")
                                        .put("expectedRevision", 2),
                                auth);
        assertEquals("DISABLED", disabled.path("status").asText());
    }

    @Test
    void listsFailedOutboxAndReplaysToPending() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var published =
                handlers.get(EventCenterPluginProvider.ACTION_PUBLISH)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put(
                                                "eventTypeId",
                                                EventCenterPluginProvider.TYPE_FRAMEWORK_PING)
                                        .set("payload", JsonNodeFactory.instance.objectNode()),
                                auth);
        String eventId = published.path("eventId").asText();
        outbox.markFailed(eventId, 1L);

        var failed =
                handlers.get(EventCenterPluginProvider.ACTION_OUTBOX_LIST_FAILED)
                        .handle(JsonNodeFactory.instance.objectNode().put("limit", 10), auth);
        assertEquals(1, failed.path("items").size());
        assertEquals(eventId, failed.path("items").get(0).path("eventId").asText());
        assertEquals("FAILED", failed.path("items").get(0).path("status").asText());

        var replayed =
                handlers.get(EventCenterPluginProvider.ACTION_OUTBOX_REPLAY)
                        .handle(
                                JsonNodeFactory.instance
                                        .objectNode()
                                        .put("eventId", eventId)
                                        .put("expectedRevision", 2),
                                auth);
        assertTrue(replayed.path("found").asBoolean());
        assertEquals("PENDING", replayed.path("status").asText());
        assertEquals(3, replayed.path("revision").asLong());

        var empty =
                handlers.get(EventCenterPluginProvider.ACTION_OUTBOX_LIST_FAILED)
                        .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(0, empty.path("items").size());
    }

    private static final class InMemoryOutbox implements EventOutboxAccess {
        private final Map<String, OutboxEvent> rows = new ConcurrentHashMap<>();
        private final Map<String, Integer> attempts = new ConcurrentHashMap<>();
        private final Map<String, String> errors = new ConcurrentHashMap<>();
        private final Map<String, EventType> types = new ConcurrentHashMap<>();
        private final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();
        private final Map<String, Delivery> deliveries = new ConcurrentHashMap<>();
        private final Map<String, String> deliveryKeyIndex = new ConcurrentHashMap<>();

        @Override
        public OutboxEvent append(
                String eventId,
                String eventTypeId,
                String payloadJson,
                int schemaVersion,
                String producerRef,
                OffsetDateTime occurredAt,
                String correlationId) {
            EventType type = types.get(eventTypeId);
            if (type == null || !"ACTIVE".equals(type.status()))
                throw new IllegalArgumentException("Unknown eventTypeId");
            OutboxEvent event =
                    new OutboxEvent(
                            eventId,
                            eventTypeId,
                            payloadJson,
                            "PENDING",
                            1L,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            rows.put(eventId, event);
            return event;
        }

        @Override
        public Optional<OutboxEvent> find(String eventId) {
            return Optional.ofNullable(rows.get(eventId));
        }

        @Override
        public List<OutboxEvent> listPending(int limit) {
            return rows.values().stream()
                    .filter(e -> "PENDING".equals(e.status()))
                    .limit(limit)
                    .toList();
        }

        @Override
        public OutboxEvent markDelivered(String eventId, long expectedRevision) {
            return transition(eventId, expectedRevision, "DELIVERED");
        }

        @Override
        public OutboxEvent markFailed(String eventId, long expectedRevision) {
            OutboxEvent failed = transition(eventId, expectedRevision, "FAILED");
            attempts.merge(eventId, 1, Integer::sum);
            return failed;
        }

        @Override
        public OutboxEvent scheduleRetryOrFail(
                String eventId, long expectedRevision, String error, int maxAttempts) {
            errors.put(eventId, error);
            return markFailed(eventId, expectedRevision);
        }

        @Override
        public List<FailedOutboxEvent> listFailed(int limit) {
            if (limit < 1 || limit > 500)
                throw new IllegalArgumentException("limit must be between 1 and 500");
            List<FailedOutboxEvent> result = new ArrayList<>();
            for (OutboxEvent event : rows.values()) {
                if (!"FAILED".equals(event.status())) continue;
                result.add(
                        new FailedOutboxEvent(
                                event.eventId(),
                                event.eventTypeId(),
                                event.payloadJson(),
                                event.status(),
                                attempts.getOrDefault(event.eventId(), 0),
                                errors.get(event.eventId()),
                                event.revision(),
                                event.createdAt(),
                                event.updatedAt()));
                if (result.size() >= limit) break;
            }
            return result;
        }

        @Override
        public OutboxEvent replayFailed(String eventId, long expectedRevision) {
            OutboxEvent current = rows.get(eventId);
            if (current == null
                    || current.revision() != expectedRevision
                    || !"FAILED".equals(current.status()))
                throw new IllegalStateException("Event outbox revision conflict");
            OutboxEvent next =
                    new OutboxEvent(
                            current.eventId(),
                            current.eventTypeId(),
                            current.payloadJson(),
                            "PENDING",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            rows.put(eventId, next);
            attempts.put(eventId, 0);
            errors.remove(eventId);
            return next;
        }

        @Override
        public List<EventType> listEventTypes() {
            return List.copyOf(types.values());
        }

        @Override
        public Optional<EventType> findEventType(String eventTypeId) {
            return Optional.ofNullable(types.get(eventTypeId));
        }

        @Override
        public EventType registerEventType(
                String eventTypeId, String displayName, int schemaVersion, Integer retentionDays) {
            EventType type =
                    new EventType(
                            eventTypeId,
                            displayName,
                            schemaVersion,
                            "ACTIVE",
                            retentionDays,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            types.put(eventTypeId, type);
            return type;
        }

        @Override
        public Subscription createSubscription(
                String subscriptionId, String eventTypeId, String consumerRef, String displayName) {
            if (!types.containsKey(eventTypeId)
                    || !"ACTIVE".equals(types.get(eventTypeId).status()))
                throw new IllegalArgumentException("Unknown eventTypeId");
            Subscription subscription =
                    new Subscription(
                            subscriptionId,
                            eventTypeId,
                            consumerRef,
                            displayName,
                            "ACTIVE",
                            1L,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            subscriptions.put(subscriptionId, subscription);
            return subscription;
        }

        @Override
        public Subscription updateSubscription(
                String subscriptionId,
                String consumerRef,
                String displayName,
                long expectedRevision) {
            Subscription current = subscriptions.get(subscriptionId);
            if (current == null
                    || current.revision() != expectedRevision
                    || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Subscription revision conflict");
            Subscription next =
                    new Subscription(
                            current.subscriptionId(),
                            current.eventTypeId(),
                            consumerRef,
                            displayName,
                            "ACTIVE",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            subscriptions.put(subscriptionId, next);
            return next;
        }

        @Override
        public Subscription disableSubscription(String subscriptionId, long expectedRevision) {
            Subscription current = subscriptions.get(subscriptionId);
            Subscription next =
                    new Subscription(
                            current.subscriptionId(),
                            current.eventTypeId(),
                            current.consumerRef(),
                            current.displayName(),
                            "DISABLED",
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            subscriptions.put(subscriptionId, next);
            return next;
        }

        @Override
        public Optional<Subscription> findSubscription(String subscriptionId) {
            return Optional.ofNullable(subscriptions.get(subscriptionId));
        }

        @Override
        public List<Subscription> listSubscriptions(String eventTypeIdOrNull) {
            return subscriptions.values().stream()
                    .filter(
                            sub ->
                                    eventTypeIdOrNull == null
                                            || eventTypeIdOrNull.isBlank()
                                            || sub.eventTypeId().equals(eventTypeIdOrNull))
                    .toList();
        }

        @Override
        public List<Subscription> listActiveSubscriptions(String eventTypeId) {
            return subscriptions.values().stream()
                    .filter(
                            sub ->
                                    "ACTIVE".equals(sub.status())
                                            && sub.eventTypeId().equals(eventTypeId))
                    .toList();
        }

        @Override
        public DeliveryClaim claimDelivery(
                String deliveryId, String eventId, String subscriptionId, String consumerRef) {
            String key = eventId + "|" + subscriptionId;
            String existingId = deliveryKeyIndex.get(key);
            if (existingId != null) {
                Delivery delivery = deliveries.get(existingId);
                if ("DELIVERED".equals(delivery.status()))
                    return new DeliveryClaim(DeliveryClaimOutcome.ALREADY_DELIVERED, delivery);
                Delivery retry =
                        new Delivery(
                                delivery.deliveryId(),
                                delivery.eventId(),
                                delivery.subscriptionId(),
                                consumerRef,
                                "CLAIMED",
                                delivery.revision() + 1,
                                delivery.createdAt(),
                                OffsetDateTime.now());
                deliveries.put(retry.deliveryId(), retry);
                return new DeliveryClaim(DeliveryClaimOutcome.RETRY, retry);
            }
            Delivery delivery =
                    new Delivery(
                            deliveryId,
                            eventId,
                            subscriptionId,
                            consumerRef,
                            "CLAIMED",
                            1L,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            deliveries.put(deliveryId, delivery);
            deliveryKeyIndex.put(key, deliveryId);
            return new DeliveryClaim(DeliveryClaimOutcome.CLAIMED, delivery);
        }

        @Override
        public Delivery completeDelivery(
                String deliveryId, long expectedRevision, String status, String lastErrorOrNull) {
            Delivery current = deliveries.get(deliveryId);
            Delivery next =
                    new Delivery(
                            current.deliveryId(),
                            current.eventId(),
                            current.subscriptionId(),
                            current.consumerRef(),
                            status,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            deliveries.put(deliveryId, next);
            return next;
        }

        @Override
        public Optional<Delivery> findDelivery(String eventId, String subscriptionId) {
            String id = deliveryKeyIndex.get(eventId + "|" + subscriptionId);
            return id == null ? Optional.empty() : Optional.ofNullable(deliveries.get(id));
        }

        @Override
        public Delivery recordDelivery(
                String deliveryId,
                String eventId,
                String subscriptionId,
                String consumerRef,
                String status) {
            Delivery delivery =
                    new Delivery(
                            deliveryId,
                            eventId,
                            subscriptionId,
                            consumerRef,
                            status,
                            1L,
                            OffsetDateTime.now(),
                            OffsetDateTime.now());
            deliveries.put(deliveryId, delivery);
            deliveryKeyIndex.put(eventId + "|" + subscriptionId, deliveryId);
            return delivery;
        }

        @Override
        public List<Delivery> listDeliveries(String eventId) {
            List<Delivery> items = new ArrayList<>();
            for (Delivery delivery : deliveries.values()) {
                if (delivery.eventId().equals(eventId)) items.add(delivery);
            }
            return items;
        }

        private OutboxEvent transition(String eventId, long expectedRevision, String status) {
            OutboxEvent current = rows.get(eventId);
            OutboxEvent next =
                    new OutboxEvent(
                            current.eventId(),
                            current.eventTypeId(),
                            current.payloadJson(),
                            status,
                            expectedRevision + 1,
                            current.createdAt(),
                            OffsetDateTime.now());
            rows.put(eventId, next);
            return next;
        }
    }
}
