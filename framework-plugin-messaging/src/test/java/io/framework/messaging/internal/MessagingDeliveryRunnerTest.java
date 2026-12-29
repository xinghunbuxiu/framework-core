package io.framework.messaging.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.messaging.MessagingChannelAccess;
import io.framework.api.plugin.PluginRuntimeAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MessagingDeliveryRunnerTest {

    private static final String OWNER = "demo.app";

    @Test
    void deliversInAppViaProviderAndRecordsReceipt() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        MessagingDeliveryProvider provider = mock(MessagingDeliveryProvider.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.messaging")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        MessagingChannelAccess.Message accepted =
                message("msg_1", "demo.inapp", "ACCEPTED", 1L, now);
        MessagingChannelAccess.Message sending = message("msg_1", "demo.inapp", "SENDING", 2L, now);
        MessagingChannelAccess.Channel channel =
                new MessagingChannelAccess.Channel(
                        "demo.inapp",
                        MessagingChannelAccess.KIND_IN_APP,
                        "InApp",
                        OWNER,
                        "ACTIVE",
                        1L,
                        now,
                        now);
        when(channels.listAccepted(50)).thenReturn(List.of(accepted));
        when(channels.claimSending(eq("msg_1"), eq(OWNER), eq(1L), any(), eq(60)))
                .thenReturn(Optional.of(sending));
        when(channels.findActive("demo.inapp", OWNER)).thenReturn(Optional.of(channel));
        when(provider.send(sending, channel))
                .thenReturn(
                        MessagingDeliveryProvider.SendResult.delivered("in_app", "inapp_msg_1"));
        when(channels.markDelivered(anyString(), anyString(), anyLong(), anyString(), anyString()))
                .thenReturn(sending);
        when(channels.appendReceipt(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        isNull()))
                .thenAnswer(
                        invocation ->
                                new MessagingChannelAccess.Receipt(
                                        invocation.getArgument(0),
                                        invocation.getArgument(1),
                                        invocation.getArgument(2),
                                        invocation.getArgument(3),
                                        invocation.getArgument(4),
                                        invocation.getArgument(5),
                                        invocation.getArgument(6),
                                        now));

        MessagingDeliveryRunner runner =
                new MessagingDeliveryRunner(channels, provider, lifecycle, 200, 50);
        runner.drainOnce(now);

        verify(provider).send(sending, channel);
        verify(channels)
                .markDelivered(eq("msg_1"), eq(OWNER), eq(2L), eq("in_app"), eq("inapp_msg_1"));
        verify(channels)
                .appendReceipt(
                        anyString(),
                        eq("msg_1"),
                        eq(OWNER),
                        eq("in_app"),
                        eq(MessagingCodes.RECEIPT_DELIVERED),
                        eq("inapp_msg_1"),
                        isNull());
        verify(channels, never()).markFailed(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void failsClosedWhenExternalProviderMissing() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        MessagingDeliveryProvider provider = mock(MessagingDeliveryProvider.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.messaging")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        MessagingChannelAccess.Message accepted =
                message("msg_2", "demo.email", "ACCEPTED", 1L, now);
        MessagingChannelAccess.Message sending = message("msg_2", "demo.email", "SENDING", 2L, now);
        MessagingChannelAccess.Channel channel =
                new MessagingChannelAccess.Channel(
                        "demo.email",
                        MessagingChannelAccess.KIND_EMAIL,
                        "Email",
                        OWNER,
                        "ACTIVE",
                        1L,
                        now,
                        now);
        when(channels.listAccepted(50)).thenReturn(List.of(accepted));
        when(channels.claimSending(eq("msg_2"), eq(OWNER), eq(1L), any(), eq(60)))
                .thenReturn(Optional.of(sending));
        when(channels.findActive("demo.email", OWNER)).thenReturn(Optional.of(channel));
        when(provider.send(sending, channel))
                .thenReturn(
                        MessagingDeliveryProvider.SendResult.failed(
                                "none", "No external messaging provider"));
        when(channels.markFailed(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(sending);
        when(channels.appendReceipt(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        isNull(),
                        anyString()))
                .thenAnswer(
                        invocation ->
                                new MessagingChannelAccess.Receipt(
                                        invocation.getArgument(0),
                                        invocation.getArgument(1),
                                        invocation.getArgument(2),
                                        invocation.getArgument(3),
                                        invocation.getArgument(4),
                                        invocation.getArgument(5),
                                        invocation.getArgument(6),
                                        now));

        MessagingDeliveryRunner runner =
                new MessagingDeliveryRunner(channels, provider, lifecycle, 200, 50);
        runner.drainOnce(now);

        verify(channels)
                .markFailed(eq("msg_2"), eq(OWNER), eq(2L), eq("No external messaging provider"));
        verify(channels)
                .appendReceipt(
                        anyString(),
                        eq("msg_2"),
                        eq(OWNER),
                        eq("none"),
                        eq(MessagingCodes.RECEIPT_FAILED),
                        isNull(),
                        anyString());
        verify(channels, never())
                .markDelivered(anyString(), anyString(), anyLong(), anyString(), anyString());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        MessagingDeliveryProvider provider = mock(MessagingDeliveryProvider.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.messaging")).thenReturn(false);
        MessagingDeliveryRunner runner =
                new MessagingDeliveryRunner(channels, provider, lifecycle, 200, 50);
        runner.drainOnce(OffsetDateTime.now(ZoneOffset.UTC));
        verify(channels, never()).listAccepted(anyInt());
        verify(provider, never()).send(any(), any());
    }

    @Test
    void marksFailedWhenProviderThrows() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        MessagingDeliveryProvider provider = mock(MessagingDeliveryProvider.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.messaging")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        MessagingChannelAccess.Message accepted =
                message("msg_3", "demo.inapp", "ACCEPTED", 3L, now);
        MessagingChannelAccess.Message sending = message("msg_3", "demo.inapp", "SENDING", 4L, now);
        MessagingChannelAccess.Channel channel =
                new MessagingChannelAccess.Channel(
                        "demo.inapp",
                        MessagingChannelAccess.KIND_IN_APP,
                        "InApp",
                        OWNER,
                        "ACTIVE",
                        1L,
                        now,
                        now);
        when(channels.listAccepted(50)).thenReturn(List.of(accepted));
        when(channels.claimSending(eq("msg_3"), eq(OWNER), eq(3L), any(), eq(60)))
                .thenReturn(Optional.of(sending));
        when(channels.findActive("demo.inapp", OWNER)).thenReturn(Optional.of(channel));
        when(provider.send(sending, channel)).thenThrow(new RuntimeException("boom"));
        when(channels.markFailed(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(sending);
        when(channels.appendReceipt(
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        anyString(),
                        isNull(),
                        anyString()))
                .thenAnswer(
                        invocation ->
                                new MessagingChannelAccess.Receipt(
                                        invocation.getArgument(0),
                                        invocation.getArgument(1),
                                        invocation.getArgument(2),
                                        invocation.getArgument(3),
                                        invocation.getArgument(4),
                                        invocation.getArgument(5),
                                        invocation.getArgument(6),
                                        now));

        MessagingDeliveryRunner runner =
                new MessagingDeliveryRunner(channels, provider, lifecycle, 200, 50);
        runner.drainOnce(now);

        verify(channels).markFailed(eq("msg_3"), eq(OWNER), eq(4L), anyString());
        verify(channels)
                .appendReceipt(
                        anyString(),
                        eq("msg_3"),
                        eq(OWNER),
                        eq(MessagingCodes.PROVIDER_NONE),
                        eq(MessagingCodes.RECEIPT_FAILED),
                        isNull(),
                        anyString());
    }

    private static MessagingChannelAccess.Message message(
            String messageId, String channelId, String status, long revision, OffsetDateTime now) {
        return new MessagingChannelAccess.Message(
                messageId, channelId, OWNER, "user:1", null, "{}", status, null, null, null, null,
                revision, now, now);
    }
}
