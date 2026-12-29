package io.framework.messaging.internal;

import io.framework.api.messaging.MessagingChannelAccess;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 默认投递：IN_APP 写入 inbox（真实副作用）；EMAIL/SMS/PUSH 无外部合同则 fail-closed（ADR-0132）。 */
@Component
public class DefaultMessagingDeliveryProvider implements MessagingDeliveryProvider {
    private final MessagingChannelAccess channels;

    public DefaultMessagingDeliveryProvider(MessagingChannelService channels) {
        this.channels = channels;
    }

    @Override
    public SendResult send(
            MessagingChannelAccess.Message message, MessagingChannelAccess.Channel channel) {
        if (message == null || channel == null)
            throw new IllegalArgumentException("message and channel are required");
        if (MessagingChannelAccess.KIND_IN_APP.equals(channel.channelKind())) {
            String providerMessageId = "inapp_" + message.messageId();
            channels.appendInbox(
                    "inbox_" + UUID.randomUUID(),
                    message.messageId(),
                    message.ownerAppCode(),
                    message.recipientRef(),
                    message.subject(),
                    message.bodyJson());
            return SendResult.delivered(MessagingCodes.PROVIDER_IN_APP, providerMessageId);
        }
        return SendResult.failed(
                MessagingCodes.PROVIDER_NONE,
                "No external messaging provider configured for channelKind="
                        + channel.channelKind()
                        + " (BLOCKED until adapter/credentials exist)");
    }
}
