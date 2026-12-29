package io.framework.event.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.event.EventBusPublisher;
import io.framework.api.event.EventOutboxAccess;
import io.framework.api.gate.ServiceActionInvoker;
import io.framework.api.plugin.PluginRuntimeAccess;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class EventOutboxDeliveryRunnerTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void publishesFansOutThenMarksDeliveredWhenOwnerPluginActive() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        EventOutboxAccess.OutboxEvent pending =
                new EventOutboxAccess.OutboxEvent(
                        "evt_1",
                        "framework.ping",
                        "{}",
                        "PENDING",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Subscription subscription =
                new EventOutboxAccess.Subscription(
                        "sub_1",
                        "framework.ping",
                        "opaque:a",
                        "A",
                        "ACTIVE",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Delivery claimed =
                new EventOutboxAccess.Delivery(
                        "dlv_1",
                        "evt_1",
                        "sub_1",
                        "opaque:a",
                        EventCodes.STATUS_CLAIMED,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(outbox.listPending(50)).thenReturn(List.of(pending));
        when(outbox.listActiveSubscriptions("framework.ping")).thenReturn(List.of(subscription));
        when(outbox.claimDelivery(anyString(), eq("evt_1"), eq("sub_1"), eq("opaque:a")))
                .thenReturn(
                        new EventOutboxAccess.DeliveryClaim(
                                EventOutboxAccess.DeliveryClaimOutcome.CLAIMED, claimed));
        EventOutboxDeliveryRunner runner =
                new EventOutboxDeliveryRunner(
                        outbox, bus, lifecycle, gateInvoker, mapper, 200, 50, 5);
        runner.drainOnce();
        verify(bus).publish(pending);
        verify(outbox)
                .completeDelivery(eq("dlv_1"), eq(1L), eq(EventCodes.STATUS_DELIVERED), isNull());
        verify(outbox).markDelivered(eq("evt_1"), eq(1L));
        verify(gateInvoker, never()).invoke(anyString(), any(), any());
    }

    @Test
    void skipsSideEffectWhenDeliveryAlreadyDelivered() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        EventOutboxAccess.OutboxEvent pending =
                new EventOutboxAccess.OutboxEvent(
                        "evt_dup",
                        "framework.ping",
                        "{}",
                        "PENDING",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Subscription gateSub =
                new EventOutboxAccess.Subscription(
                        "sub_gate",
                        "framework.ping",
                        "gate:messaging.message.send",
                        "Gate",
                        "ACTIVE",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Delivery done =
                new EventOutboxAccess.Delivery(
                        "dlv_done",
                        "evt_dup",
                        "sub_gate",
                        "gate:messaging.message.send",
                        EventCodes.STATUS_DELIVERED,
                        2L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(outbox.listPending(50)).thenReturn(List.of(pending));
        when(outbox.listActiveSubscriptions("framework.ping")).thenReturn(List.of(gateSub));
        when(outbox.claimDelivery(anyString(), eq("evt_dup"), eq("sub_gate"), anyString()))
                .thenReturn(
                        new EventOutboxAccess.DeliveryClaim(
                                EventOutboxAccess.DeliveryClaimOutcome.ALREADY_DELIVERED, done));
        EventOutboxDeliveryRunner runner =
                new EventOutboxDeliveryRunner(
                        outbox, bus, lifecycle, gateInvoker, mapper, 200, 50, 5);
        runner.drainOnce();
        verify(gateInvoker, never()).invoke(anyString(), any(), any());
        verify(outbox, never()).completeDelivery(anyString(), anyLong(), anyString(), any());
        verify(outbox).markDelivered(eq("evt_dup"), eq(1L));
    }

    @Test
    void gateSchemeInvokesAndRecordsDeliveredWithoutFailingOutbox() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        EventOutboxAccess.OutboxEvent pending =
                new EventOutboxAccess.OutboxEvent(
                        "evt_2",
                        "framework.ping",
                        "{\"channelId\":\"ch_1\",\"recipientRef\":\"user:1\"}",
                        "PENDING",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Subscription gateSub =
                new EventOutboxAccess.Subscription(
                        "sub_gate",
                        "framework.ping",
                        "gate:messaging.message.send",
                        "Gate",
                        "ACTIVE",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Subscription noopSub =
                new EventOutboxAccess.Subscription(
                        "sub_noop",
                        "framework.ping",
                        "noop:ok",
                        "Noop",
                        "ACTIVE",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Delivery gateClaim =
                new EventOutboxAccess.Delivery(
                        "dlv_gate",
                        "evt_2",
                        "sub_gate",
                        "gate:messaging.message.send",
                        EventCodes.STATUS_CLAIMED,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Delivery noopClaim =
                new EventOutboxAccess.Delivery(
                        "dlv_noop",
                        "evt_2",
                        "sub_noop",
                        "noop:ok",
                        EventCodes.STATUS_CLAIMED,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(outbox.listPending(50)).thenReturn(List.of(pending));
        when(outbox.listActiveSubscriptions("framework.ping"))
                .thenReturn(List.of(gateSub, noopSub));
        when(outbox.claimDelivery(anyString(), eq("evt_2"), eq("sub_gate"), anyString()))
                .thenReturn(
                        new EventOutboxAccess.DeliveryClaim(
                                EventOutboxAccess.DeliveryClaimOutcome.CLAIMED, gateClaim));
        when(outbox.claimDelivery(anyString(), eq("evt_2"), eq("sub_noop"), anyString()))
                .thenReturn(
                        new EventOutboxAccess.DeliveryClaim(
                                EventOutboxAccess.DeliveryClaimOutcome.CLAIMED, noopClaim));
        EventOutboxDeliveryRunner runner =
                new EventOutboxDeliveryRunner(
                        outbox, bus, lifecycle, gateInvoker, mapper, 200, 50, 5);
        runner.drainOnce();
        verify(gateInvoker).invoke(eq("messaging.message.send"), any(), any());
        verify(outbox)
                .completeDelivery(
                        eq("dlv_gate"), eq(1L), eq(EventCodes.STATUS_DELIVERED), isNull());
        verify(outbox)
                .completeDelivery(
                        eq("dlv_noop"), eq(1L), eq(EventCodes.STATUS_DELIVERED), isNull());
        verify(outbox).markDelivered(eq("evt_2"), eq(1L));
    }

    @Test
    void gateSchemeRecordsFailedWhenInvokeThrowsWithoutFailingOutbox() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        doThrow(new IllegalStateException("not configured"))
                .when(gateInvoker)
                .invoke(anyString(), any(), any());
        EventOutboxAccess.OutboxEvent pending =
                new EventOutboxAccess.OutboxEvent(
                        "evt_3",
                        "framework.ping",
                        "{}",
                        "PENDING",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Subscription gateSub =
                new EventOutboxAccess.Subscription(
                        "sub_gate",
                        "framework.ping",
                        "gate:messaging.message.send",
                        "Gate",
                        "ACTIVE",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        EventOutboxAccess.Delivery gateClaim =
                new EventOutboxAccess.Delivery(
                        "dlv_gate",
                        "evt_3",
                        "sub_gate",
                        "gate:messaging.message.send",
                        EventCodes.STATUS_CLAIMED,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(outbox.listPending(50)).thenReturn(List.of(pending));
        when(outbox.listActiveSubscriptions("framework.ping")).thenReturn(List.of(gateSub));
        when(outbox.claimDelivery(anyString(), eq("evt_3"), eq("sub_gate"), anyString()))
                .thenReturn(
                        new EventOutboxAccess.DeliveryClaim(
                                EventOutboxAccess.DeliveryClaimOutcome.CLAIMED, gateClaim));
        EventOutboxDeliveryRunner runner =
                new EventOutboxDeliveryRunner(
                        outbox, bus, lifecycle, gateInvoker, mapper, 200, 50, 5);
        runner.drainOnce();
        verify(outbox)
                .completeDelivery(
                        eq("dlv_gate"), eq(1L), eq(EventCodes.STATUS_FAILED), anyString());
        verify(outbox).markDelivered(eq("evt_3"), eq(1L));
    }

    @Test
    void schedulesRetryWhenBusPublishFails() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(true);
        EventOutboxAccess.OutboxEvent pending =
                new EventOutboxAccess.OutboxEvent(
                        "evt_4",
                        "framework.ping",
                        "{}",
                        "PENDING",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        when(outbox.listPending(50)).thenReturn(List.of(pending));
        doThrow(new IllegalStateException("broker down")).when(bus).publish(pending);
        EventOutboxDeliveryRunner runner =
                new EventOutboxDeliveryRunner(
                        outbox, bus, lifecycle, gateInvoker, mapper, 200, 50, 5);
        runner.drainOnce();
        verify(outbox).scheduleRetryOrFail(eq("evt_4"), eq(1L), anyString(), eq(5));
        verify(outbox, never()).markDelivered(anyString(), anyLong());
        verify(outbox, never()).markFailed(anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        EventOutboxService outbox = mock(EventOutboxService.class);
        EventBusPublisher bus = mock(EventBusPublisher.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        ServiceActionInvoker gateInvoker = mock(ServiceActionInvoker.class);
        when(lifecycle.isRegisteredForOwner("io.framework.event")).thenReturn(false);
        EventOutboxDeliveryRunner runner =
                new EventOutboxDeliveryRunner(
                        outbox, bus, lifecycle, gateInvoker, mapper, 200, 50, 5);
        runner.drainOnce();
        verify(outbox, never()).listPending(anyInt());
        verify(bus, never()).publish(any());
        verify(outbox, never()).listActiveSubscriptions(anyString());
        verify(gateInvoker, never()).invoke(anyString(), any(), any());
    }
}
