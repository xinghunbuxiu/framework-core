package io.framework.api.messaging;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 消息中心：通道目录 + 发送受理账本 + Provider 投递（ADR-0046/0052/0059/0078/0132）。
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
        String providerRef,
        String providerMessageId,
        String lastError,
        OffsetDateTime lockedUntil,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record InboxItem(
        String inboxId,
        String messageId,
        String recipientRef,
        String subject,
        String bodyJson,
        OffsetDateTime createdAt
    ) {}

    record Receipt(
        String receiptId,
        String messageId,
        String providerRef,
        String outcome,
        String providerMessageId,
        String rawPayloadJson,
        OffsetDateTime createdAt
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

    /**
     * 死信：FAILED / UNKNOWN（ADR-0149）。
     */
    List<Message> listFailedOrUnknown(int limit);

    /**
     * 人工重放：FAILED/UNKNOWN → ACCEPTED，清 last_error / lock。
     */
    Message replayFailedOrUnknown(String messageId, long expectedRevision);

    /**
     * ACCEPTED → SENDING 领取租约；冲突或非 ACCEPTED 返回 empty。
     */
    Optional<Message> claimSending(
        String messageId,
        long expectedRevision,
        OffsetDateTime now,
        int leaseSeconds
    );

    Message markSent(
        String messageId,
        long expectedRevision,
        String providerRef,
        String providerMessageId
    );

    Message markDelivered(
        String messageId,
        long expectedRevision,
        String providerRef,
        String providerMessageId
    );

    Message markFailed(String messageId, long expectedRevision, String error);

    Message markUnknown(
        String messageId,
        long expectedRevision,
        String providerRef,
        String providerMessageId,
        String error
    );

    InboxItem appendInbox(
        String inboxId,
        String messageId,
        String recipientRef,
        String subject,
        String bodyJson
    );

    List<InboxItem> listInbox(String recipientRef, int limit);

    Receipt appendReceipt(
        String receiptId,
        String messageId,
        String providerRef,
        String outcome,
        String providerMessageId,
        String rawPayloadJson
    );

    List<Receipt> listReceipts(String messageId, int limit);
}
