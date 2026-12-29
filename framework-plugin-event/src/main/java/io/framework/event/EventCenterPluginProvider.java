package io.framework.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.node.NodeHandler;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 事件中心：类型目录、持久 outbox、订阅与投递账本（ADR-0035/0042/0083）。 */
public final class EventCenterPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(io.framework.event.internal.EventPluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.event";

    public static final String CATALOG_CONTRIBUTION_KEY = "catalog";
    public static final String CATALOG_NODE_TYPE = "APP.io.framework.event/CATALOG";
    public static final String ACTION_TYPE_LIST = "event.type.list";
    public static final String ACTION_TYPE_GET = "event.type.get";
    public static final String ACTION_TYPE_REGISTER = "event.type.register";
    public static final String ACTION_PUBLISH = "event.publish";
    public static final String ACTION_OUTBOX_GET = "event.outbox.get";
    public static final String ACTION_OUTBOX_LIST_FAILED = "event.outbox.list-failed";
    public static final String ACTION_OUTBOX_REPLAY = "event.outbox.replay";
    public static final String ACTION_SUBSCRIPTION_CREATE = "event.subscription.create";
    public static final String ACTION_SUBSCRIPTION_UPDATE = "event.subscription.update";
    public static final String ACTION_SUBSCRIPTION_GET = "event.subscription.get";
    public static final String ACTION_SUBSCRIPTION_LIST = "event.subscription.list";
    public static final String ACTION_SUBSCRIPTION_DISABLE = "event.subscription.disable";
    public static final String ACTION_DELIVERY_LIST = "event.delivery.list";

    public static final String SERVICE_OUTBOX = "framework.event.outbox";
    public static final String TYPE_FRAMEWORK_PING = "framework.ping";
    private static final String STATUS_ACTIVE = "ACTIVE";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        Map<String, NodeHandler> handlers = new LinkedHashMap<>();
        handlers.put(ACTION_TYPE_LIST, this::listTypes);
        handlers.put(ACTION_TYPE_GET, this::getType);
        handlers.put(ACTION_TYPE_REGISTER, this::registerType);
        handlers.put(ACTION_PUBLISH, this::publish);
        handlers.put(ACTION_OUTBOX_GET, this::getOutbox);
        handlers.put(ACTION_OUTBOX_LIST_FAILED, this::listFailedOutbox);
        handlers.put(ACTION_OUTBOX_REPLAY, this::replayOutbox);
        handlers.put(ACTION_SUBSCRIPTION_CREATE, this::createSubscription);
        handlers.put(ACTION_SUBSCRIPTION_UPDATE, this::updateSubscription);
        handlers.put(ACTION_SUBSCRIPTION_GET, this::getSubscription);
        handlers.put(ACTION_SUBSCRIPTION_LIST, this::listSubscriptions);
        handlers.put(ACTION_SUBSCRIPTION_DISABLE, this::disableSubscription);
        handlers.put(ACTION_DELIVERY_LIST, this::listDeliveries);
        return List.of(new NodeContribution(CATALOG_CONTRIBUTION_KEY, Map.copyOf(handlers)));
    }

    private JsonNode listTypes(JsonNode input, AuthenticatedContext context) {
        List<EventTypeView> items =
                outbox().listEventTypes().stream().map(EventTypeView::from).toList();
        return mapper.valueToTree(new TypeListResponse(items));
    }

    private JsonNode getType(JsonNode input, AuthenticatedContext context) {
        TypeGetRequest request = read(input, TypeGetRequest.class);
        return outbox().findEventType(request.eventTypeId())
                .<JsonNode>map(
                        type ->
                                mapper.valueToTree(
                                        new TypeGetResponse(
                                                true,
                                                type.eventTypeId(),
                                                type.displayName(),
                                                type.schemaVersion(),
                                                type.status())))
                .orElseGet(
                        () ->
                                mapper.valueToTree(
                                        new TypeGetResponse(false, null, null, null, null)));
    }

    private JsonNode registerType(JsonNode input, AuthenticatedContext context) {
        TypeRegisterRequest request = read(input, TypeRegisterRequest.class);
        if (request.eventTypeId() == null || request.eventTypeId().isBlank())
            throw new IllegalArgumentException("eventTypeId is required");
        if (request.displayName() == null || request.displayName().isBlank())
            throw new IllegalArgumentException("displayName is required");
        int schemaVersion = request.schemaVersion() == null ? 1 : request.schemaVersion();
        EventOutboxAccess.EventType stored =
                outbox().registerEventType(
                                request.eventTypeId(),
                                request.displayName(),
                                schemaVersion,
                                request.retentionDays());
        return mapper.valueToTree(EventTypeView.from(stored));
    }

    private JsonNode publish(JsonNode input, AuthenticatedContext context) {
        PublishRequest request = read(input, PublishRequest.class);
        if (request.eventTypeId() == null || request.eventTypeId().isBlank())
            throw new IllegalArgumentException("eventTypeId is required");
        EventOutboxAccess.EventType type =
                outbox().findEventType(request.eventTypeId())
                        .orElseThrow(() -> new IllegalArgumentException("Unknown eventTypeId"));
        if (!STATUS_ACTIVE.equals(type.status()))
            throw new IllegalArgumentException("eventTypeId is not ACTIVE");
        String eventId = "evt_" + UUID.randomUUID();
        String payloadJson =
                request.payload() == null || request.payload().isNull()
                        ? "{}"
                        : request.payload().toString();
        int schemaVersion =
                request.schemaVersion() == null ? type.schemaVersion() : request.schemaVersion();
        java.time.OffsetDateTime occurredAt = null;
        if (request.occurredAt() != null && !request.occurredAt().isBlank())
            occurredAt = java.time.OffsetDateTime.parse(request.occurredAt());
        EventOutboxAccess.OutboxEvent stored =
                outbox().append(
                                eventId,
                                request.eventTypeId(),
                                payloadJson,
                                schemaVersion,
                                request.producerRef(),
                                occurredAt,
                                request.correlationId());
        return mapper.valueToTree(
                new PublishResponse(true, stored.eventId(), stored.eventTypeId(), stored.status()));
    }

    private JsonNode getOutbox(JsonNode input, AuthenticatedContext context) {
        OutboxGetRequest request = read(input, OutboxGetRequest.class);
        return outbox().find(request.eventId())
                .<JsonNode>map(event -> mapper.valueToTree(OutboxGetResponse.found(event)))
                .orElseGet(() -> mapper.valueToTree(OutboxGetResponse.missing()));
    }

    private JsonNode listFailedOutbox(JsonNode input, AuthenticatedContext context) {
        OutboxListFailedRequest request = read(input, OutboxListFailedRequest.class);
        int limit = request.limit() == null ? 50 : request.limit();
        List<FailedOutboxView> items =
                outbox().listFailed(limit).stream().map(FailedOutboxView::from).toList();
        return mapper.valueToTree(new OutboxListFailedResponse(items));
    }

    private JsonNode replayOutbox(JsonNode input, AuthenticatedContext context) {
        OutboxReplayRequest request = read(input, OutboxReplayRequest.class);
        if (request.eventId() == null || request.eventId().isBlank())
            throw new IllegalArgumentException("eventId is required");
        EventOutboxAccess.OutboxEvent replayed =
                outbox().replayFailed(request.eventId(), request.expectedRevision());
        return mapper.valueToTree(OutboxGetResponse.found(replayed));
    }

    private JsonNode createSubscription(JsonNode input, AuthenticatedContext context) {
        SubscriptionCreateRequest request = read(input, SubscriptionCreateRequest.class);
        if (request.eventTypeId() == null || request.eventTypeId().isBlank())
            throw new IllegalArgumentException("eventTypeId is required");
        EventOutboxAccess.EventType type =
                outbox().findEventType(request.eventTypeId())
                        .orElseThrow(() -> new IllegalArgumentException("Unknown eventTypeId"));
        if (!STATUS_ACTIVE.equals(type.status()))
            throw new IllegalArgumentException("eventTypeId is not ACTIVE");
        String subscriptionId =
                request.subscriptionId() == null || request.subscriptionId().isBlank()
                        ? "sub_" + UUID.randomUUID()
                        : request.subscriptionId();
        return mapper.valueToTree(
                SubscriptionView.from(
                        outbox().createSubscription(
                                        subscriptionId,
                                        request.eventTypeId(),
                                        request.consumerRef(),
                                        request.displayName())));
    }

    private JsonNode updateSubscription(JsonNode input, AuthenticatedContext context) {
        SubscriptionUpdateRequest request = read(input, SubscriptionUpdateRequest.class);
        return mapper.valueToTree(
                SubscriptionView.from(
                        outbox().updateSubscription(
                                        request.subscriptionId(),
                                        request.consumerRef(),
                                        request.displayName(),
                                        request.expectedRevision())));
    }

    private JsonNode getSubscription(JsonNode input, AuthenticatedContext context) {
        SubscriptionGetRequest request = read(input, SubscriptionGetRequest.class);
        return outbox().findSubscription(request.subscriptionId())
                .<JsonNode>map(sub -> mapper.valueToTree(SubscriptionGetResponse.found(sub)))
                .orElseGet(() -> mapper.valueToTree(SubscriptionGetResponse.missing()));
    }

    private JsonNode listSubscriptions(JsonNode input, AuthenticatedContext context) {
        SubscriptionListRequest request = read(input, SubscriptionListRequest.class);
        List<SubscriptionView> items =
                outbox().listSubscriptions(request.eventTypeId()).stream()
                        .map(SubscriptionView::from)
                        .toList();
        return mapper.valueToTree(new SubscriptionListResponse(items));
    }

    private JsonNode disableSubscription(JsonNode input, AuthenticatedContext context) {
        SubscriptionDisableRequest request = read(input, SubscriptionDisableRequest.class);
        return mapper.valueToTree(
                SubscriptionView.from(
                        outbox().disableSubscription(
                                        request.subscriptionId(), request.expectedRevision())));
    }

    private JsonNode listDeliveries(JsonNode input, AuthenticatedContext context) {
        DeliveryListRequest request = read(input, DeliveryListRequest.class);
        List<DeliveryView> items =
                outbox().listDeliveries(request.eventId()).stream()
                        .map(DeliveryView::from)
                        .toList();
        return mapper.valueToTree(new DeliveryListResponse(items));
    }

    private EventOutboxAccess outbox() {
        return pluginContext.service(SERVICE_OUTBOX, EventOutboxAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record EventTypeView(
            String eventTypeId,
            String displayName,
            int schemaVersion,
            String status,
            Integer retentionDays) {
        static EventTypeView from(EventOutboxAccess.EventType type) {
            return new EventTypeView(
                    type.eventTypeId(),
                    type.displayName(),
                    type.schemaVersion(),
                    type.status(),
                    type.retentionDays());
        }
    }

    private record TypeListResponse(List<EventTypeView> items) {}

    private record TypeGetRequest(String eventTypeId) {}

    private record TypeGetResponse(
            boolean found,
            String eventTypeId,
            String displayName,
            Integer schemaVersion,
            String status) {}

    private record TypeRegisterRequest(
            String eventTypeId, String displayName, Integer schemaVersion, Integer retentionDays) {}

    private record PublishRequest(
            String eventTypeId,
            JsonNode payload,
            Integer schemaVersion,
            String producerRef,
            String occurredAt,
            String correlationId) {}

    private record PublishResponse(
            boolean accepted, String eventId, String eventTypeId, String status) {}

    private record OutboxGetRequest(String eventId) {}

    private record OutboxListFailedRequest(Integer limit) {}

    private record OutboxReplayRequest(String eventId, long expectedRevision) {}

    private record OutboxGetResponse(
            boolean found,
            String eventId,
            String eventTypeId,
            String payloadJson,
            String status,
            Long revision) {
        static OutboxGetResponse found(EventOutboxAccess.OutboxEvent event) {
            return new OutboxGetResponse(
                    true,
                    event.eventId(),
                    event.eventTypeId(),
                    event.payloadJson(),
                    event.status(),
                    event.revision());
        }

        static OutboxGetResponse missing() {
            return new OutboxGetResponse(false, null, null, null, null, null);
        }
    }

    private record FailedOutboxView(
            String eventId,
            String eventTypeId,
            String payloadJson,
            String status,
            int attemptCount,
            String lastError,
            long revision) {
        static FailedOutboxView from(EventOutboxAccess.FailedOutboxEvent event) {
            return new FailedOutboxView(
                    event.eventId(),
                    event.eventTypeId(),
                    event.payloadJson(),
                    event.status(),
                    event.attemptCount(),
                    event.lastError(),
                    event.revision());
        }
    }

    private record OutboxListFailedResponse(List<FailedOutboxView> items) {}

    private record SubscriptionCreateRequest(
            String subscriptionId, String eventTypeId, String consumerRef, String displayName) {}

    private record SubscriptionUpdateRequest(
            String subscriptionId, String consumerRef, String displayName, long expectedRevision) {}

    private record SubscriptionGetRequest(String subscriptionId) {}

    private record SubscriptionListRequest(String eventTypeId) {}

    private record SubscriptionDisableRequest(String subscriptionId, long expectedRevision) {}

    private record DeliveryListRequest(String eventId) {}

    private record SubscriptionView(
            String subscriptionId,
            String eventTypeId,
            String consumerRef,
            String displayName,
            String status,
            long revision) {
        static SubscriptionView from(EventOutboxAccess.Subscription subscription) {
            return new SubscriptionView(
                    subscription.subscriptionId(),
                    subscription.eventTypeId(),
                    subscription.consumerRef(),
                    subscription.displayName(),
                    subscription.status(),
                    subscription.revision());
        }
    }

    private record SubscriptionListResponse(List<SubscriptionView> items) {}

    private record SubscriptionGetResponse(
            boolean found,
            String subscriptionId,
            String eventTypeId,
            String consumerRef,
            String displayName,
            String status,
            Long revision) {
        static SubscriptionGetResponse found(EventOutboxAccess.Subscription subscription) {
            return new SubscriptionGetResponse(
                    true,
                    subscription.subscriptionId(),
                    subscription.eventTypeId(),
                    subscription.consumerRef(),
                    subscription.displayName(),
                    subscription.status(),
                    subscription.revision());
        }

        static SubscriptionGetResponse missing() {
            return new SubscriptionGetResponse(false, null, null, null, null, null, null);
        }
    }

    private record DeliveryView(
            String deliveryId,
            String eventId,
            String subscriptionId,
            String consumerRef,
            String status,
            long revision) {
        static DeliveryView from(EventOutboxAccess.Delivery delivery) {
            return new DeliveryView(
                    delivery.deliveryId(),
                    delivery.eventId(),
                    delivery.subscriptionId(),
                    delivery.consumerRef(),
                    delivery.status(),
                    delivery.revision());
        }
    }

    private record DeliveryListResponse(List<DeliveryView> items) {}
}
