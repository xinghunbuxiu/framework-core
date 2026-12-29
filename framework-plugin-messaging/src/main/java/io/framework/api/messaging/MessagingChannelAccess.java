package io.framework.api.messaging;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 消息中心：通道目录 + 发送受理账本 + Provider 投递（ADR-0046/0052/0059/0078/0132/0166）。
 *
 * <p>{@code channelId} / {@code messageId} / inbox / receipt 均为 APP 内唯一 （PK 含 {@code
 * ownerAppCode}）；错主与不存在不可区分。
 *
 * <p>服务标识：{@code framework.messaging.channel} / {@code 1.0.0}。
 */
public interface MessagingChannelAccess {
    String SERVICE_ID = "framework.messaging.channel";
    String CONTRACT_VERSION = "1.0.0";

    String KIND_EMAIL = "EMAIL";
    String KIND_SMS = "SMS";
    String KIND_IN_APP = "IN_APP";
    String KIND_PUSH = "PUSH";

    record Channel(
            String channelId,
            String channelKind,
            String displayName,
            String ownerAppCode,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Message(
            String messageId,
            String channelId,
            String ownerAppCode,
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
            OffsetDateTime updatedAt) {}

    record InboxItem(
            String inboxId,
            String messageId,
            String ownerAppCode,
            String recipientRef,
            String subject,
            String bodyJson,
            OffsetDateTime createdAt) {}

    record Receipt(
            String receiptId,
            String messageId,
            String ownerAppCode,
            String providerRef,
            String outcome,
            String providerMessageId,
            String rawPayloadJson,
            OffsetDateTime createdAt) {}

    Channel create(String channelId, String channelKind, String displayName, String ownerAppCode);

    Channel update(
            String channelId, String displayName, long expectedRevision, String ownerAppCode);

    Channel disable(String channelId, long expectedRevision, String ownerAppCode);

    /** Host-internal enumeration；{@code ownerAppCode} 可空表示不过滤归属。 Gate 必须传入 CallerApp owner。 */
    List<Channel> listActive(String ownerAppCode);

    Optional<Channel> find(String channelId, String ownerAppCode);

    Optional<Channel> findActive(String channelId, String ownerAppCode);

    /** Host-internal id-only lookup. Ambiguous when multiple Apps share {@code channelId}. */
    Optional<Channel> findActive(String channelId);

    Message appendAccepted(
            String messageId,
            String channelId,
            String ownerAppCode,
            String recipientRef,
            String subject,
            String bodyJson);

    Optional<Message> findMessage(String messageId, String ownerAppCode);

    /** Host runner poll：全局 ACCEPTED 队列。 */
    List<Message> listAccepted(int limit);

    List<Message> listFailedOrUnknown(String ownerAppCode, int limit);

    Message replayFailedOrUnknown(String messageId, String ownerAppCode, long expectedRevision);

    Optional<Message> claimSending(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            OffsetDateTime now,
            int leaseSeconds);

    Message markSent(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            String providerRef,
            String providerMessageId);

    Message markDelivered(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            String providerRef,
            String providerMessageId);

    Message markFailed(String messageId, String ownerAppCode, long expectedRevision, String error);

    Message markUnknown(
            String messageId,
            String ownerAppCode,
            long expectedRevision,
            String providerRef,
            String providerMessageId,
            String error);

    InboxItem appendInbox(
            String inboxId,
            String messageId,
            String ownerAppCode,
            String recipientRef,
            String subject,
            String bodyJson);

    List<InboxItem> listInbox(String recipientRef, String ownerAppCode, int limit);

    Receipt appendReceipt(
            String receiptId,
            String messageId,
            String ownerAppCode,
            String providerRef,
            String outcome,
            String providerMessageId,
            String rawPayloadJson);

    List<Receipt> listReceipts(String messageId, String ownerAppCode, int limit);
}
