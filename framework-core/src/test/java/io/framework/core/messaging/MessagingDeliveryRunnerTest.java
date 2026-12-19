package io.framework.core.messaging;

import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MessagingDeliveryRunnerTest {

    @Test
    void marksAcceptedMessagesDeliveredWhenOwnerPluginActive() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.messaging")).thenReturn(true);
        MessagingChannelAccess.Message accepted = new MessagingChannelAccess.Message(
            "msg_1", "demo.email", "user:1", null, "{}", "ACCEPTED", 1L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(channels.listAccepted(50)).thenReturn(List.of(accepted));
        MessagingDeliveryRunner runner = new MessagingDeliveryRunner(channels, lifecycle, 200, 50);
        runner.drainOnce();
        verify(channels).markDelivered(eq("msg_1"), eq(1L));
        verify(channels, never()).markFailed(anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.messaging")).thenReturn(false);
        MessagingDeliveryRunner runner = new MessagingDeliveryRunner(channels, lifecycle, 200, 50);
        runner.drainOnce();
        verify(channels, never()).listAccepted(50);
    }

    @Test
    void marksFailedWhenDeliverThrows() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.messaging")).thenReturn(true);
        MessagingChannelAccess.Message accepted = new MessagingChannelAccess.Message(
            "msg_2", "demo.email", "user:1", null, "{}", "ACCEPTED", 2L,
            OffsetDateTime.now(), OffsetDateTime.now());
        when(channels.listAccepted(50)).thenReturn(List.of(accepted));
        when(channels.markDelivered("msg_2", 2L)).thenThrow(new RuntimeException("boom"));
        MessagingDeliveryRunner runner = new MessagingDeliveryRunner(channels, lifecycle, 200, 50);
        runner.drainOnce();
        verify(channels).markFailed(eq("msg_2"), eq(2L));
    }
}
