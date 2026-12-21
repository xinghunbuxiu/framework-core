package io.framework.core.messaging;

import io.framework.api.messaging.MessagingChannelAccess;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DefaultMessagingDeliveryProviderTest {

    @Test
    void inAppWritesInboxAndReturnsDelivered() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        MessagingChannelAccess.Message message = new MessagingChannelAccess.Message(
            "msg_1", "demo.inapp", "user:1", "Hi", "{\"t\":1}", "SENDING",
            null, null, null, null, 2L, now, now);
        MessagingChannelAccess.Channel channel = new MessagingChannelAccess.Channel(
            "demo.inapp", MessagingChannelAccess.KIND_IN_APP, "InApp", "ACTIVE", 1L, now, now);
        when(channels.appendInbox(anyString(), eq("msg_1"), eq("user:1"), eq("Hi"), eq("{\"t\":1}")))
            .thenReturn(new MessagingChannelAccess.InboxItem(
                "inbox_1", "msg_1", "user:1", "Hi", "{\"t\":1}", now));

        DefaultMessagingDeliveryProvider provider = new DefaultMessagingDeliveryProvider(channels);
        MessagingDeliveryProvider.SendResult result = provider.send(message, channel);

        assertEquals(MessagingDeliveryProvider.Outcome.DELIVERED, result.outcome());
        assertEquals(MessagingCodes.PROVIDER_IN_APP, result.providerRef());
        assertEquals("inapp_msg_1", result.providerMessageId());
        verify(channels).appendInbox(anyString(), eq("msg_1"), eq("user:1"), eq("Hi"), eq("{\"t\":1}"));
    }

    @Test
    void emailFailsClosedWithoutExternalProvider() {
        MessagingChannelService channels = mock(MessagingChannelService.class);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        MessagingChannelAccess.Message message = new MessagingChannelAccess.Message(
            "msg_2", "demo.email", "user:1", null, "{}", "SENDING",
            null, null, null, null, 2L, now, now);
        MessagingChannelAccess.Channel channel = new MessagingChannelAccess.Channel(
            "demo.email", MessagingChannelAccess.KIND_EMAIL, "Email", "ACTIVE", 1L, now, now);

        DefaultMessagingDeliveryProvider provider = new DefaultMessagingDeliveryProvider(channels);
        MessagingDeliveryProvider.SendResult result = provider.send(message, channel);

        assertEquals(MessagingDeliveryProvider.Outcome.FAILED, result.outcome());
        assertTrue(result.error().contains("BLOCKED"));
    }
}
