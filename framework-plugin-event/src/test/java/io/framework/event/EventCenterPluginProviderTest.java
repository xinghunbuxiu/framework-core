package io.framework.event;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventCenterPluginProviderTest {
    private final EventCenterPluginProvider provider = new EventCenterPluginProvider();
    private final InMemoryOutbox outbox = new InMemoryOutbox();
    private final PluginContext context = new PluginContext() {
        @Override
        @SuppressWarnings("unchecked")
        public <T> T service(String serviceId, Class<T> serviceContract) {
            if (EventCenterPluginProvider.SERVICE_OUTBOX.equals(serviceId))
                return (T) outbox;
            throw new IllegalStateException("unexpected " + serviceId);
        }

        @Override public Map<String, String> configuration() { return Map.of(); }
    };
    private final AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());

    @Test
    void contributesCatalogNode() {
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, Function.identity()));
        assertEquals(1, byKey.size());
        assertTrue(byKey.get(EventCenterPluginProvider.CATALOG_CONTRIBUTION_KEY).handlers()
            .containsKey(EventCenterPluginProvider.ACTION_PUBLISH));
        assertTrue(byKey.get(EventCenterPluginProvider.CATALOG_CONTRIBUTION_KEY).handlers()
            .containsKey(EventCenterPluginProvider.ACTION_SUBSCRIPTION_CREATE));
        assertTrue(byKey.get(EventCenterPluginProvider.CATALOG_CONTRIBUTION_KEY).handlers()
            .containsKey(EventCenterPluginProvider.ACTION_SUBSCRIPTION_UPDATE));
        assertTrue(byKey.get(EventCenterPluginProvider.CATALOG_CONTRIBUTION_KEY).handlers()
            .containsKey(EventCenterPluginProvider.ACTION_DELIVERY_LIST));
    }

    @Test
    void publishesKnownTypeIntoDurableOutbox() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var listed = handlers.get(EventCenterPluginProvider.ACTION_TYPE_LIST)
            .handle(JsonNodeFactory.instance.objectNode(), auth);
        assertEquals(1, listed.path("items").size());
        assertEquals(EventCenterPluginProvider.TYPE_FRAMEWORK_PING,
            listed.path("items").get(0).path("eventTypeId").asText());

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(EventCenterPluginProvider.ACTION_PUBLISH)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("eventTypeId", "any.type"), auth));

        var published = handlers.get(EventCenterPluginProvider.ACTION_PUBLISH)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("eventTypeId", EventCenterPluginProvider.TYPE_FRAMEWORK_PING)
                .set("payload", JsonNodeFactory.instance.objectNode().put("n", 1)), auth);
        assertTrue(published.path("accepted").asBoolean());
        assertEquals("PENDING", published.path("status").asText());

        var stored = handlers.get(EventCenterPluginProvider.ACTION_OUTBOX_GET)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("eventId", published.path("eventId").asText()), auth);
        assertTrue(stored.path("found").asBoolean());
        assertFalse(stored.path("payloadJson").asText().isBlank());
    }

    @Test
    void createsListsUpdatesAndDisablesSubscription() {
        var handlers = provider.contribute(context).iterator().next().handlers();
        var created = handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_CREATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("subscriptionId", "sub_ping")
                .put("eventTypeId", EventCenterPluginProvider.TYPE_FRAMEWORK_PING)
                .put("consumerRef", "opaque:consumer-a")
                .put("displayName", "Ping consumer"), auth);
        assertEquals("sub_ping", created.path("subscriptionId").asText());
        assertEquals("ACTIVE", created.path("status").asText());

        assertThrows(IllegalArgumentException.class, () ->
            handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_CREATE)
                .handle(JsonNodeFactory.instance.objectNode()
                    .put("eventTypeId", "unknown.type")
                    .put("consumerRef", "x")
                    .put("displayName", "bad"), auth));

        var listed = handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_LIST)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("eventTypeId", EventCenterPluginProvider.TYPE_FRAMEWORK_PING), auth);
        assertEquals(1, listed.path("items").size());

        var updated = handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_UPDATE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("subscriptionId", "sub_ping")
                .put("consumerRef", "opaque:consumer-b")
                .put("displayName", "Ping consumer v2")
                .put("expectedRevision", 1), auth);
        assertEquals("Ping consumer v2", updated.path("displayName").asText());
        assertEquals("opaque:consumer-b", updated.path("consumerRef").asText());
        assertEquals(EventCenterPluginProvider.TYPE_FRAMEWORK_PING, updated.path("eventTypeId").asText());
        assertEquals(2, updated.path("revision").asLong());

        var disabled = handlers.get(EventCenterPluginProvider.ACTION_SUBSCRIPTION_DISABLE)
            .handle(JsonNodeFactory.instance.objectNode()
                .put("subscriptionId", "sub_ping")
                .put("expectedRevision", 2), auth);
        assertEquals("DISABLED", disabled.path("status").asText());
    }

    private static final class InMemoryOutbox implements EventOutboxAccess {
        private final ConcurrentHashMap<String, OutboxEvent> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Subscription> subscriptions = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Delivery> deliveries = new ConcurrentHashMap<>();

        @Override
        public OutboxEvent append(String eventId, String eventTypeId, String payloadJson) {
            OutboxEvent event = new OutboxEvent(eventId, eventTypeId, payloadJson, "PENDING", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            rows.put(eventId, event);
            return event;
        }

        @Override
        public Optional<OutboxEvent> find(String eventId) {
            return Optional.ofNullable(rows.get(eventId));
        }

        @Override
        public List<OutboxEvent> listPending(int limit) {
            return rows.values().stream().filter(e -> "PENDING".equals(e.status())).limit(limit).toList();
        }

        @Override
        public OutboxEvent markDelivered(String eventId, long expectedRevision) {
            return transition(eventId, expectedRevision, "DELIVERED");
        }

        @Override
        public OutboxEvent markFailed(String eventId, long expectedRevision) {
            return transition(eventId, expectedRevision, "FAILED");
        }

        @Override
        public Subscription createSubscription(
            String subscriptionId, String eventTypeId, String consumerRef, String displayName
        ) {
            Subscription subscription = new Subscription(subscriptionId, eventTypeId, consumerRef,
                displayName, "ACTIVE", 1L, OffsetDateTime.now(), OffsetDateTime.now());
            subscriptions.put(subscriptionId, subscription);
            return subscription;
        }

        @Override
        public Subscription updateSubscription(
            String subscriptionId, String consumerRef, String displayName, long expectedRevision
        ) {
            Subscription current = subscriptions.get(subscriptionId);
            if (current == null || current.revision() != expectedRevision
                || !"ACTIVE".equals(current.status()))
                throw new IllegalStateException("Subscription revision conflict");
            Subscription next = new Subscription(current.subscriptionId(), current.eventTypeId(),
                consumerRef, displayName, "ACTIVE", expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
            subscriptions.put(subscriptionId, next);
            return next;
        }

        @Override
        public Subscription disableSubscription(String subscriptionId, long expectedRevision) {
            Subscription current = subscriptions.get(subscriptionId);
            Subscription next = new Subscription(current.subscriptionId(), current.eventTypeId(),
                current.consumerRef(), current.displayName(), "DISABLED", expectedRevision + 1,
                current.createdAt(), OffsetDateTime.now());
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
                .filter(sub -> eventTypeIdOrNull == null || eventTypeIdOrNull.isBlank()
                    || sub.eventTypeId().equals(eventTypeIdOrNull))
                .toList();
        }

        @Override
        public List<Subscription> listActiveSubscriptions(String eventTypeId) {
            return subscriptions.values().stream()
                .filter(sub -> "ACTIVE".equals(sub.status()) && sub.eventTypeId().equals(eventTypeId))
                .toList();
        }

        @Override
        public Delivery recordDelivery(
            String deliveryId, String eventId, String subscriptionId, String consumerRef, String status
        ) {
            Delivery delivery = new Delivery(deliveryId, eventId, subscriptionId, consumerRef, status,
                1L, OffsetDateTime.now(), OffsetDateTime.now());
            deliveries.put(deliveryId, delivery);
            return delivery;
        }

        @Override
        public List<Delivery> listDeliveries(String eventId) {
            List<Delivery> items = new ArrayList<>();
            for (Delivery delivery : deliveries.values()) {
                if (delivery.eventId().equals(eventId))
                    items.add(delivery);
            }
            return items;
        }

        private OutboxEvent transition(String eventId, long expectedRevision, String status) {
            OutboxEvent current = rows.get(eventId);
            OutboxEvent next = new OutboxEvent(current.eventId(), current.eventTypeId(), current.payloadJson(),
                status, expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(eventId, next);
            return next;
        }
    }
}
