package io.framework.api.messaging;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 消息中心：通道目录 + 发送受理账本 + LOCAL 投递（ADR-0046/0052/0059/0078）。
 *
 * <p>服务标识：{@code framework.messaging.channel} / {@code 1.0.0}。
 */
public interface MessagingChannelAccess {

    String KIND_EMAIL = "EMAIL";
    String KIND_SMS = "SMS";
    String KIND_IN_APP = "IN_APP";
    String KIND_PUSH = "PUSH";

    record Channel(
        String channelId,
        String channelKind,
        String displayName,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Message(
        String messageId,
        String channelId,
        String recipientRef,
        String subject,
        String bodyJson,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Channel create(String channelId, String channelKind, String displayName);

    Channel update(String channelId, String displayName, long expectedRevision);

    Channel disable(String channelId, long expectedRevision);

    List<Channel> listActive();

    Optional<Channel> find(String channelId);

    Optional<Channel> findActive(String channelId);

    Message appendAccepted(
        String messageId,
        String channelId,
        String recipientRef,
        String subject,
        String bodyJson
    );

    Optional<Message> findMessage(String messageId);

    List<Message> listAccepted(int limit);

    Message markDelivered(String messageId, long expectedRevision);

    Message markFailed(String messageId, long expectedRevision);
}
