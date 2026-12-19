package io.framework.core.event;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.event.EventBusPublisher;
import io.framework.api.event.EventOutboxAccess;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventOutboxDeliveryRunnerTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void publishesFansOutThenMarksDeliveredWhenOwnerPluginActive() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        EventGateInvoker gateInvoker = mock(EventGateInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        EventOutboxAccess.OutboxEvent pending = new EventOutboxAccess.OutboxEvent(
            "evt_1", "framework.ping", "{}", "PENDING", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        EventOutboxAccess.Subscription subscription = new EventOutboxAccess.Subscription(
            "sub_1", "framework.ping", "opaque:a", "A", "ACTIVE", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(outbox.listPending(50)).thenReturn(List.of(pending));
        when(outbox.listActiveSubscriptions("framework.ping")).thenReturn(List.of(subscription));
        EventOutboxDeliveryRunner runner =
            new EventOutboxDeliveryRunner(outbox, bus, lifecycle, gateInvoker, mapper, 200, 50);
        runner.drainOnce();
        verify(bus).publish(pending);
        verify(outbox).recordDelivery(anyString(), eq("evt_1"), eq("sub_1"), eq("opaque:a"),
            eq(EventCodes.STATUS_DELIVERED));
        verify(outbox).markDelivered(eq("evt_1"), eq(1L));
        verify(gateInvoker, never()).invoke(anyString(), any(), any());
    }

    @Test
    void gateSchemeInvokesAndRecordsDeliveredWithoutFailingOutbox() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        EventGateInvoker gateInvoker = mock(EventGateInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        EventOutboxAccess.OutboxEvent pending = new EventOutboxAccess.OutboxEvent(
            "evt_2", "framework.ping",
            "{\"channelId\":\"ch_1\",\"recipientRef\":\"user:1\"}",
            "PENDING", 1L, OffsetDateTime.now(), OffsetDateTime.now());
        EventOutboxAccess.Subscription gateSub = new EventOutboxAccess.Subscription(
            "sub_gate", "framework.ping", "gate:messaging.message.send", "Gate", "ACTIVE", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        EventOutboxAccess.Subscription noopSub = new EventOutboxAccess.Subscription(
            "sub_noop", "framework.ping", "noop:ok", "Noop", "ACTIVE", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(outbox.listPending(50)).thenReturn(List.of(pending));
        when(outbox.listActiveSubscriptions("framework.ping"))
            .thenReturn(List.of(gateSub, noopSub));
        EventOutboxDeliveryRunner runner =
            new EventOutboxDeliveryRunner(outbox, bus, lifecycle, gateInvoker, mapper, 200, 50);
        runner.drainOnce();
        verify(gateInvoker).invoke(eq("messaging.message.send"), any(), any());
        verify(outbox).recordDelivery(anyString(), eq("evt_2"), eq("sub_gate"),
            eq("gate:messaging.message.send"), eq(EventCodes.STATUS_DELIVERED));
        verify(outbox).recordDelivery(anyString(), eq("evt_2"), eq("sub_noop"),
            eq("noop:ok"), eq(EventCodes.STATUS_DELIVERED));
        verify(outbox).markDelivered(eq("evt_2"), eq(1L));
    }

    @Test
    void gateSchemeRecordsFailedWhenInvokeThrowsWithoutFailingOutbox() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        EventGateInvoker gateInvoker = mock(EventGateInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        doThrow(new IllegalStateException("not configured"))
            .when(gateInvoker).invoke(anyString(), any(), any());
        EventOutboxAccess.OutboxEvent pending = new EventOutboxAccess.OutboxEvent(
            "evt_3", "framework.ping", "{}", "PENDING", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        EventOutboxAccess.Subscription gateSub = new EventOutboxAccess.Subscription(
            "sub_gate", "framework.ping", "gate:messaging.message.send", "Gate", "ACTIVE", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(outbox.listPending(50)).thenReturn(List.of(pending));
        when(outbox.listActiveSubscriptions("framework.ping")).thenReturn(List.of(gateSub));
        EventOutboxDeliveryRunner runner =
            new EventOutboxDeliveryRunner(outbox, bus, lifecycle, gateInvoker, mapper, 200, 50);
        runner.drainOnce();
        verify(outbox).recordDelivery(anyString(), eq("evt_3"), eq("sub_gate"),
            eq("gate:messaging.message.send"), eq(EventCodes.STATUS_FAILED));
        verify(outbox).markDelivered(eq("evt_3"), eq(1L));
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        EventGateInvoker gateInvoker = mock(EventGateInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(false);
        EventOutboxDeliveryRunner runner =
            new EventOutboxDeliveryRunner(outbox, bus, lifecycle, gateInvoker, mapper, 200, 50);
        runner.drainOnce();
        verify(outbox, never()).listPending(50);
        verify(bus, never()).publish(any());
        verify(outbox, never()).listActiveSubscriptions(anyString());
        verify(gateInvoker, never()).invoke(anyString(), any(), any());
    }
}
