package io.framework.api.payment;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 收款账户目录、opaque scope USES、下单/退款受理与渠道完成
 * （ADR-0038/0051/0057/0064…0067/0072/0086/0087/0088/0089/0092…0100/0165）。
 *
 * <p>{@code accountId} / {@code orderId} / {@code refundId} 均为 APP 内唯一 （PK 含 {@code
 * ownerAppCode}）；错主与不存在不可区分。
 *
 * <p>服务标识：{@code framework.payment.account} / {@code 1.0.0}。
 */
public interface PaymentAccountAccess {
    String SERVICE_ID = "framework.payment.account";
    String CONTRACT_VERSION = "1.0.0";

    record Account(
            String accountId,
            String displayName,
            String channel,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            String ownerAppCode,
            String frameworkNodeId,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Account create(
            String accountId,
            String displayName,
            String channel,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            String ownerAppCode);

    Account update(
            String accountId,
            String displayName,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            long expectedRevision,
            String ownerAppCode);

    Account disable(String accountId, long expectedRevision, String ownerAppCode);

    Account bindFrameworkNode(
            String accountId, String frameworkNodeId, long expectedRevision, String ownerAppCode);

    Account clearFrameworkNode(String accountId, long expectedRevision, String ownerAppCode);

    /** Host-internal enumeration；{@code ownerAppCode} 可空表示不过滤归属。 Gate 必须传入 CallerApp owner。 */
    List<Account> listActive(String channel, String ownerAppCode);

    /**
     * Host-internal id-only lookup. Ambiguous when multiple Apps share {@code accountId}
     * (ADR-0165); returns the row only when exactly one ACTIVE match exists, otherwise empty.
     * Prefer {@link #findActive(String, String)}.
     */
    Optional<Account> findActive(String accountId);

    /** ACTIVE Account 且 {@code ownerAppCode} 匹配时返回；否则 empty。 */
    Optional<Account> findActive(String accountId, String ownerAppCode);

    record ScopeBinding(
            String scopeRef,
            String accountId,
            String ownerAppCode,
            String sourceNodeId,
            String targetNodeId,
            String relationId,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    /** {@code sourceNodeId} 可空；若账户已 bind-node 且传入 source，则投影并按 ADR-0104 自动物化。 */
    ScopeBinding bindScope(
            String scopeRef, String accountId, String ownerAppCode, String sourceNodeId);

    ScopeBinding unbindScope(
            String scopeRef, String accountId, String ownerAppCode, long expectedRevision);

    /** 写入投影后按 ADR-0104 自动物化 Core {@code fw_node_relation}。 */
    ScopeBinding reifyScope(
            String scopeRef,
            String accountId,
            String ownerAppCode,
            String sourceNodeId,
            long expectedRevision);

    /** 将已投影的 ACTIVE USES 镜像写入 Core {@code fw_node_relation}（ADR-0057/0104；修复/重物化）。 */
    ScopeBinding materializeRelation(
            String scopeRef, String accountId, String ownerAppCode, long expectedRevision);

    List<ScopeBinding> listActiveBindingsByScope(String scopeRef);

    record Order(
            String orderId,
            String accountId,
            String ownerAppCode,
            long amountMinor,
            String currency,
            String subject,
            String bizRef,
            String payloadJson,
            String status,
            String channelTradeId,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Order appendAcceptedOrder(
            String orderId,
            String accountId,
            String ownerAppCode,
            long amountMinor,
            String currency,
            String subject,
            String bizRef,
            String payloadJson);

    Optional<Order> findOrder(String orderId, String ownerAppCode);

    /** Host-internal drain of ACCEPTED orders across Apps（completion runner）。 */
    List<Order> listAcceptedOrders(int limit);

    Order markOrderCompleted(
            String orderId, String ownerAppCode, long expectedRevision, String channelTradeId);

    Order markOrderFailed(String orderId, String ownerAppCode, long expectedRevision);

    /**
     * 渠道预下单（ADR-0087/0092）。订单须为 ACCEPTED；返回客户端调起参数 JSON，订单仍保持 ACCEPTED。
     *
     * @param buyerRef 微信 JSAPI 为 openId；支付宝小程序为 buyer_id； {@code payMode=QR|H5|APP} 时可空
     * @param payMode {@code JSAPI}（默认）、{@code QR}、{@code H5} 或 {@code APP}（ADR-0092/0097）
     */
    PrepayOutcome prepayOrder(
            String orderId, String ownerAppCode, String buyerRef, String clientIp, String payMode);

    /**
     * @see #prepayOrder(String, String, String, String, String)
     */
    default PrepayOutcome prepayOrder(
            String orderId, String ownerAppCode, String buyerRef, String clientIp) {
        return prepayOrder(orderId, ownerAppCode, buyerRef, clientIp, "JSAPI");
    }

    /** 转发渠道原始回调：验签后按 out_trade_no 完结订单（ADR-0087）。 */
    Order completeFromChannelNotify(String accountId, String ownerAppCode, String rawBody);

    /**
     * 付款码被扫（ADR-0093）。同步成功则 COMPLETED；用户支付中则保持 ACCEPTED 并 {@code pending=true}。 若订单已 COMPLETED
     * 则幂等返回。
     */
    ChargeCodeOutcome chargeWithAuthCode(
            String orderId, String ownerAppCode, String authCode, String clientIp);

    /** 渠道查单 reconcile（ADR-0094）。已支付则 COMPLETED；支付中/未支付保持 ACCEPTED。 若订单已 COMPLETED 则幂等返回。 */
    SyncChannelOutcome syncFromChannel(String orderId, String ownerAppCode);

    /** 渠道关单（ADR-0095）。成功则账本 {@code FAILED}；已 FAILED 幂等返回。 {@code COMPLETED} 禁止关单。 */
    CloseChannelOutcome closeOnChannel(String orderId, String ownerAppCode);

    /** 支付中撤销（ADR-0096）。成功则账本 {@code FAILED}；已 FAILED 幂等返回。 {@code COMPLETED} 禁止撤销。 */
    CancelChannelOutcome cancelOnChannel(String orderId, String ownerAppCode);

    record PrepayOutcome(
            String orderId,
            String prepayId,
            String clientParamsJson,
            String status,
            long revision) {}

    record ChargeCodeOutcome(
            String orderId,
            boolean paid,
            boolean pending,
            String channelTradeId,
            String pendingCode,
            String status,
            long revision) {}

    record SyncChannelOutcome(
            String orderId,
            boolean paid,
            boolean pending,
            String channelTradeId,
            String tradeState,
            String status,
            long revision) {}

    record CloseChannelOutcome(String orderId, boolean closed, String status, long revision) {}

    record CancelChannelOutcome(String orderId, boolean cancelled, String status, long revision) {}

    record Refund(
            String refundId,
            String orderId,
            String ownerAppCode,
            long amountMinor,
            String reason,
            String payloadJson,
            String status,
            String channelRefundId,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Refund appendAcceptedRefund(
            String refundId,
            String orderId,
            String ownerAppCode,
            long amountMinor,
            String reason,
            String payloadJson);

    Optional<Refund> findRefund(String refundId, String ownerAppCode);

    /** Host-internal drain of ACCEPTED refunds across Apps（completion runner）。 */
    List<Refund> listAcceptedRefunds(int limit);

    Refund markRefundCompleted(
            String refundId, String ownerAppCode, long expectedRevision, String channelRefundId);

    Refund markRefundFailed(String refundId, String ownerAppCode, long expectedRevision);

    /**
     * 渠道退款执行（ADR-0089）。退款须为 ACCEPTED；关联订单须 COMPLETED。 成功后写入 {@code channelRefundId} 并 COMPLETED。
     */
    Refund executeChannelRefund(String refundId, String ownerAppCode);

    /** 退款查单 reconcile（ADR-0098）。已退款则 COMPLETED；处理中/未完成保持 ACCEPTED。 若退款已 COMPLETED 则幂等返回。 */
    SyncRefundOutcome syncRefundFromChannel(String refundId, String ownerAppCode);

    /**
     * 渠道对账单下载（ADR-0099）。不写账本；微信返回 CSV 正文，支付宝返回下载 URL。
     *
     * @param billDate {@code yyyy-MM-dd}
     * @param billType 可空；微信默认 {@code ALL}，支付宝默认 {@code trade}
     */
    DownloadBillOutcome downloadBill(
            String accountId, String ownerAppCode, String billDate, String billType);

    /**
     * 渠道资金账单下载（ADR-0100）。不写账本；微信返回 CSV 正文，支付宝返回下载 URL。
     *
     * @param billDate {@code yyyy-MM-dd}
     * @param billType 可空；微信默认 {@code Basic}（account_type），支付宝默认 {@code signcustomer}
     */
    DownloadBillOutcome downloadFundFlow(
            String accountId, String ownerAppCode, String billDate, String billType);

    record SyncRefundOutcome(
            String refundId,
            boolean refunded,
            boolean pending,
            String channelRefundId,
            String refundState,
            String status,
            long revision) {}

    record DownloadBillOutcome(
            String accountId,
            String billDate,
            String billType,
            String delivery,
            String content,
            String downloadUrl) {}
}
