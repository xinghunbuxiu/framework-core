package io.framework.payment.internal;

import io.framework.api.payment.PaymentAccountAccess;

/**
 * Host 渠道端口（ADR-0072/0086/0087/0088/0089/0092/0093/0094/0095/0096/0097/0098/0099/0100）。
 * <ul>
 *   <li>{@code local}：{@link #charge}/{@link #refund} 合成证据，runner 自动完成</li>
 *   <li>{@code notify}：runner 停；Gate {@code notify-complete}</li>
 *   <li>{@code channel}：{@link #prepay}/{@link #chargeCode}/{@link #queryOrder}/
 *       {@link #queryRefund}/{@link #closeOrder}/{@link #cancelOrder}/
 *       {@link #downloadBill}/{@link #downloadFundFlow}/{@link #verifyNotify}/{@link #refund}
 *       由 Framework 执行；runner 停</li>
 * </ul>
 */
public interface PaymentChannelAdapter {
    record ChargeResult(String channelTradeId) {}

    record RefundResult(String channelRefundId) {}

    /** 客户端调起参数（JSON 对象字符串）+ 渠道预下单 id。 */
    record PrepayResult(String prepayId, String clientParamsJson) {}

    /**
     * 付款码被扫结果。{@code paid=true} 时 {@code channelTradeId} 必填；
     * {@code pending=true} 时保持 ACCEPTED，等回调或重试。
     */
    record ChargeCodeResult(boolean paid, boolean pending, String channelTradeId, String pendingCode) {}

    /**
     * 查单结果（ADR-0094）。{@code paid=true} 时 {@code channelTradeId} 必填；
     * {@code pending=true} 表示支付中；否则未支付/关闭等。
     */
    record QueryOrderResult(boolean paid, boolean pending, String channelTradeId, String tradeState) {}

    /**
     * 退款查单结果（ADR-0098）。{@code refunded=true} 时 {@code channelRefundId} 必填；
     * {@code pending=true} 表示处理中。
     */
    record QueryRefundResult(
        boolean refunded,
        boolean pending,
        String channelRefundId,
        String refundState
    ) {}

    /**
     * 对账单下载结果（ADR-0099）。{@code delivery=CONTENT} 时 {@code content} 必填；
     * {@code delivery=URL} 时 {@code downloadUrl} 必填。
     */
    record DownloadBillResult(
        String delivery,
        String content,
        String downloadUrl,
        String billType
    ) {}

    /**
     * 渠道异步通知验签结果（ADR-0138：含金额/币种供账本核对）。
     *
     * @param amountMinor 通知中的实付金额（最小货币单位）；缺失时为 null（调用方应拒绝）
     * @param currency ISO-4217；缺失时为 null
     */
    record NotifyResult(
        String orderId,
        String channelTradeId,
        Long amountMinor,
        String currency
    ) {
        public NotifyResult(String orderId, String channelTradeId) {
            this(orderId, channelTradeId, null, null);
        }
    }

    ChargeResult charge(PaymentAccountAccess.Order order, PaymentAccountAccess.Account account);

    RefundResult refund(
        PaymentAccountAccess.Refund refund,
        PaymentAccountAccess.Order order,
        PaymentAccountAccess.Account account
    );

    /**
     * 渠道预下单。默认不支持；{@code channel} 模式适配器必须实现。
     *
     * @param buyerRef 微信 JSAPI 为 openId；支付宝小程序为 buyer_id；{@code payMode=QR} 时可空
     * @param payMode {@link PaymentPayModes#JSAPI}（默认）、{@link PaymentPayModes#QR}、
     *                {@link PaymentPayModes#H5} 或 {@link PaymentPayModes#APP}
     */
    default PrepayResult prepay(
        PaymentAccountAccess.Order order,
        PaymentAccountAccess.Account account,
        String buyerRef,
        String clientIp,
        String payMode
    ) {
        throw new UnsupportedOperationException("prepay not supported by this channel adapter");
    }

    default PrepayResult prepay(
        PaymentAccountAccess.Order order,
        PaymentAccountAccess.Account account,
        String buyerRef,
        String clientIp
    ) {
        return prepay(order, account, buyerRef, clientIp, PaymentPayModes.JSAPI);
    }

    /** 验签并解析回调。默认不支持。 */
    default NotifyResult verifyNotify(PaymentAccountAccess.Account account, String rawBody) {
        throw new UnsupportedOperationException("verifyNotify not supported by this channel adapter");
    }

    /** 付款码被扫。默认不支持；{@code channel} 模式适配器须实现（ADR-0093）。 */
    default ChargeCodeResult chargeCode(
        PaymentAccountAccess.Order order,
        PaymentAccountAccess.Account account,
        String authCode,
        String clientIp
    ) {
        throw new UnsupportedOperationException("chargeCode not supported by this channel adapter");
    }

    /** 渠道查单。默认不支持；{@code channel} 模式适配器须实现（ADR-0094）。 */
    default QueryOrderResult queryOrder(
        PaymentAccountAccess.Order order,
        PaymentAccountAccess.Account account
    ) {
        throw new UnsupportedOperationException("queryOrder not supported by this channel adapter");
    }

    /** 渠道关单。默认不支持；{@code channel} 模式适配器须实现（ADR-0095）。 */
    default void closeOrder(
        PaymentAccountAccess.Order order,
        PaymentAccountAccess.Account account
    ) {
        throw new UnsupportedOperationException("closeOrder not supported by this channel adapter");
    }

    /** 支付中撤销。默认不支持；{@code channel} 模式适配器须实现（ADR-0096）。 */
    default void cancelOrder(
        PaymentAccountAccess.Order order,
        PaymentAccountAccess.Account account
    ) {
        throw new UnsupportedOperationException("cancelOrder not supported by this channel adapter");
    }

    /** 退款查单。默认不支持；{@code channel} 模式适配器须实现（ADR-0098）。 */
    default QueryRefundResult queryRefund(
        PaymentAccountAccess.Refund refund,
        PaymentAccountAccess.Order order,
        PaymentAccountAccess.Account account
    ) {
        throw new UnsupportedOperationException("queryRefund not supported by this channel adapter");
    }

    /**
     * 对账单下载。默认不支持；{@code channel} 模式适配器须实现（ADR-0099）。
     *
     * @param billDate {@code yyyy-MM-dd}
     * @param billType 可空；渠道默认见适配器
     */
    default DownloadBillResult downloadBill(
        PaymentAccountAccess.Account account,
        String billDate,
        String billType
    ) {
        throw new UnsupportedOperationException("downloadBill not supported by this channel adapter");
    }

    /**
     * 资金账单下载。默认不支持；{@code channel} 模式适配器须实现（ADR-0100）。
     *
     * @param billDate {@code yyyy-MM-dd}
     * @param billType 可空；微信默认 {@code Basic}，支付宝默认 {@code signcustomer}
     */
    default DownloadBillResult downloadFundFlow(
        PaymentAccountAccess.Account account,
        String billDate,
        String billType
    ) {
        throw new UnsupportedOperationException("downloadFundFlow not supported by this channel adapter");
    }
}
