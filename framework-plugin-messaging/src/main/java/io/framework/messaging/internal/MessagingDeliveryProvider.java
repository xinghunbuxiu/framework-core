package io.framework.messaging.internal;

import io.framework.api.messaging.MessagingChannelAccess;

/**
 * 消息渠道投递端口（ADR-0132）。Runner 必须经此发出真实副作用，禁止空转标成功。
 */
public interface MessagingDeliveryProvider {

    enum Outcome {
        SENT,
        DELIVERED,
        FAILED,
        UNKNOWN
    }

    record SendResult(
        Outcome outcome,
        String providerRef,
        String providerMessageId,
        String error
    ) {
        public static SendResult delivered(String providerRef, String providerMessageId) {
            return new SendResult(Outcome.DELIVERED, providerRef, providerMessageId, null);
        }

        public static SendResult sent(String providerRef, String providerMessageId) {
            return new SendResult(Outcome.SENT, providerRef, providerMessageId, null);
        }

        public static SendResult failed(String providerRef, String error) {
            return new SendResult(Outcome.FAILED, providerRef, null, error);
        }

        public static SendResult unknown(String providerRef, String providerMessageId, String error) {
            return new SendResult(Outcome.UNKNOWN, providerRef, providerMessageId, error);
        }
    }

    SendResult send(MessagingChannelAccess.Message message, MessagingChannelAccess.Channel channel);
}
