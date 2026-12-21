package io.framework.event;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.security.AuthenticatedContext;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 事件中心：类型目录、持久 outbox、订阅与投递账本（ADR-0035/0042/0083）。
 */
public final class EventCenterPluginProvider implements FrameworkPluginProvider {
    public static final String PLUGIN_ID = "io.framework.event";

    public static final String CATALOG_CONTRIBUTION_KEY = "catalog";
    public static final String CATALOG_NODE_TYPE = "APP.io.framework.event/CATALOG";
    public static final String ACTION_TYPE_LIST = "event.type.list";
    public static final String ACTION_TYPE_GET = "event.type.get";
    public static final String ACTION_PUBLISH = "event.publish";
    public static final String ACTION_OUTBOX_GET = "event.outbox.get";
    public static final String ACTION_SUBSCRIPTION_CREATE = "event.subscription.create";
    public static final String ACTION_SUBSCRIPTION_UPDATE = "event.subscription.update";
    public static final String ACTION_SUBSCRIPTION_GET = "event.subscription.get";
    public static final String ACTION_SUBSCRIPTION_LIST = "event.subscription.list";
    public static final String ACTION_SUBSCRIPTION_DISABLE = "event.subscription.disable";
    public static final String ACTION_DELIVERY_LIST = "event.delivery.list";

    public static final String SERVICE_OUTBOX = "framework.event.outbox";
    public static final String TYPE_FRAMEWORK_PING = "framework.ping";

    private final ObjectMapper mapper = new ObjectMapper();
    private final List<EventTypeView> catalog = List.of(
        new EventTypeView(TYPE_FRAMEWORK_PING, "Framework ping")
    );
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(new NodeContribution(CATALOG_CONTRIBUTION_KEY, Map.of(
            ACTION_TYPE_LIST, this::listTypes,
            ACTION_TYPE_GET, this::getType,
            ACTION_PUBLISH, this::publish,
            ACTION_OUTBOX_GET, this::getOutbox,
            ACTION_SUBSCRIPTION_CREATE, this::createSubscription,
            ACTION_SUBSCRIPTION_UPDATE, this::updateSubscription,
            ACTION_SUBSCRIPTION_GET, this::getSubscription,
            ACTION_SUBSCRIPTION_LIST, this::listSubscriptions,
            ACTION_SUBSCRIPTION_DISABLE, this::disableSubscription,
            ACTION_DELIVERY_LIST, this::listDeliveries)));
    }

    private JsonNode listTypes(JsonNode input, AuthenticatedContext context) {
        return mapper.valueToTree(new TypeListResponse(catalog));
    }

    private JsonNode getType(JsonNode input, AuthenticatedContext context) {
        TypeGetRequest request = read(input, TypeGetRequest.class);
        Optional<EventTypeView> match = catalog.stream()
            .filter(type -> type.eventTypeId().equals(request.eventTypeId()))
            .findFirst();
        return match
            .<JsonNode>map(type -> mapper.valueToTree(new TypeGetResponse(true, type.eventTypeId(), type.displayName())))
            .orElseGet(() -> mapper.valueToTree(new TypeGetResponse(false, null, null)));
    }

    private JsonNode publish(JsonNode input, AuthenticatedContext context) {
        PublishRequest request = read(input, PublishRequest.class);
        if (request.eventTypeId() == null || request.eventTypeId().isBlank())
            throw new IllegalArgumentException("eventTypeId is required");
        boolean known = catalog.stream().anyMatch(type -> type.eventTypeId().equals(request.eventTypeId()));
        if (!known)
            throw new IllegalArgumentException("Unknown eventTypeId");
        String eventId = "evt_" + UUID.randomUUID();
        String payloadJson = request.payload() == null || request.payload().isNull()
            ? "{}"
            : request.payload().toString();
        EventOutboxAccess.OutboxEvent stored = outbox().append(eventId, request.eventTypeId(), payloadJson);
        return mapper.valueToTree(new PublishResponse(
            true,
            stored.eventId(),
            stored.eventTypeId(),
            stored.status()));
    }

    private JsonNode getOutbox(JsonNode input, AuthenticatedContext context) {
        OutboxGetRequest request = read(input, OutboxGetRequest.class);
        return outbox().find(request.eventId())
            .<JsonNode>map(event -> mapper.valueToTree(OutboxGetResponse.found(event)))
            .orElseGet(() -> mapper.valueToTree(OutboxGetResponse.missing()));
    }

    private JsonNode createSubscription(JsonNode input, AuthenticatedContext context) {
        SubscriptionCreateRequest request = read(input, SubscriptionCreateRequest.class);
        if (request.eventTypeId() == null || request.eventTypeId().isBlank())
            throw new IllegalArgumentException("eventTypeId is required");
        boolean known = catalog.stream().anyMatch(type -> type.eventTypeId().equals(request.eventTypeId()));
        if (!known)
            throw new IllegalArgumentException("Unknown eventTypeId");
        String subscriptionId = request.subscriptionId() == null || request.subscriptionId().isBlank()
            ? "sub_" + UUID.randomUUID()
            : request.subscriptionId();
        return mapper.valueToTree(SubscriptionView.from(outbox().createSubscription(
            subscriptionId,
            request.eventTypeId(),
            request.consumerRef(),
            request.displayName())));
    }

    private JsonNode updateSubscription(JsonNode input, AuthenticatedContext context) {
        SubscriptionUpdateRequest request = read(input, SubscriptionUpdateRequest.class);
        return mapper.valueToTree(SubscriptionView.from(outbox().updateSubscription(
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
        List<SubscriptionView> items = outbox().listSubscriptions(request.eventTypeId()).stream()
            .map(SubscriptionView::from)
            .toList();
        return mapper.valueToTree(new SubscriptionListResponse(items));
    }

    private JsonNode disableSubscription(JsonNode input, AuthenticatedContext context) {
        SubscriptionDisableRequest request = read(input, SubscriptionDisableRequest.class);
        return mapper.valueToTree(SubscriptionView.from(
            outbox().disableSubscription(request.subscriptionId(), request.expectedRevision())));
    }

    private JsonNode listDeliveries(JsonNode input, AuthenticatedContext context) {
        DeliveryListRequest request = read(input, DeliveryListRequest.class);
        List<DeliveryView> items = outbox().listDeliveries(request.eventId()).stream()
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
            throw new IllegalArgumentException("Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record EventTypeView(String eventTypeId, String displayName) {}
    private record TypeListResponse(List<EventTypeView> items) {}
    private record TypeGetRequest(String eventTypeId) {}
    private record TypeGetResponse(boolean found, String eventTypeId, String displayName) {}
    private record PublishRequest(String eventTypeId, JsonNode payload) {}
    private record PublishResponse(boolean accepted, String eventId, String eventTypeId, String status) {}
    private record OutboxGetRequest(String eventId) {}
    private record OutboxGetResponse(
        boolean found,
        String eventId,
        String eventTypeId,
        String payloadJson,
        String status,
        Long revision
    ) {
        static OutboxGetResponse found(EventOutboxAccess.OutboxEvent event) {
            return new OutboxGetResponse(true, event.eventId(), event.eventTypeId(),
                event.payloadJson(), event.status(), event.revision());
        }

        static OutboxGetResponse missing() {
            return new OutboxGetResponse(false, null, null, null, null, null);
        }
    }

    private record SubscriptionCreateRequest(
        String subscriptionId,
        String eventTypeId,
        String consumerRef,
        String displayName
    ) {}
    private record SubscriptionUpdateRequest(
        String subscriptionId,
        String consumerRef,
        String displayName,
        long expectedRevision
    ) {}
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
        long revision
    ) {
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
        Long revision
    ) {
        static SubscriptionGetResponse found(EventOutboxAccess.Subscription subscription) {
            return new SubscriptionGetResponse(true, subscription.subscriptionId(),
                subscription.eventTypeId(), subscription.consumerRef(),
                subscription.displayName(), subscription.status(), subscription.revision());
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
        long revision
    ) {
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
