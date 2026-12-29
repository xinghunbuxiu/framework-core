package io.framework.payment.internal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.payment.PaymentAccountAccess;
import io.framework.api.secret.SecretMaterialAccess;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * {@code mode=channel}：Framework 执行微信/支付宝预下单、被扫、查单、关单、撤销、对账单、
 * 资金账单、回调验签与退款（ADR-0087/0088/0089/0093/0094/0095/0096/0099/0100）。
 */
@Component
@ConditionalOnProperty(prefix = "framework.payment.channel", name = "mode", havingValue = "channel")
public class ChannelExecutingPaymentChannelAdapter implements PaymentChannelAdapter {
    private final SecretMaterialAccess secrets;
    private final WechatPayV2Support wechat;
    private final AlipayOpenApiSupport alipay;
    private final ObjectMapper mapper;

    public ChannelExecutingPaymentChannelAdapter(SecretMaterialAccess secrets) {
        this(secrets, new WechatPayV2Support(), new AlipayOpenApiSupport(), new ObjectMapper());
    }

    ChannelExecutingPaymentChannelAdapter(
            SecretMaterialAccess secrets,
            WechatPayV2Support wechat,
            AlipayOpenApiSupport alipay,
            ObjectMapper mapper) {
        this.secrets = secrets;
        this.wechat = wechat;
        this.alipay = alipay;
        this.mapper = mapper;
    }

    ChannelExecutingPaymentChannelAdapter(
            SecretMaterialAccess secrets, WechatPayV2Support wechat, ObjectMapper mapper) {
        this(secrets, wechat, new AlipayOpenApiSupport(), mapper);
    }

    @Override
    public ChargeResult charge(
            PaymentAccountAccess.Order order, PaymentAccountAccess.Account account) {
        throw new IllegalStateException(
                "framework.payment.channel.mode=channel; use payment.order.prepay + ingest-notify");
    }

    @Override
    public RefundResult refund(
            PaymentAccountAccess.Refund refund,
            PaymentAccountAccess.Order order,
            PaymentAccountAccess.Account account) {
        if (account == null || order == null || refund == null)
            throw new IllegalArgumentException("refund, order and account are required");
        if (!PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new IllegalArgumentException("order must be COMPLETED for channel refund");
        if (order.channelTradeId() == null || order.channelTradeId().isBlank())
            throw new IllegalArgumentException(
                    "order channelTradeId is required for channel refund");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            String channelRefundId =
                    wechat.refund(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            resolveWechatMerchantCert(account),
                            order.orderId(),
                            refund.refundId(),
                            (int) order.amountMinor(),
                            (int) refund.amountMinor(),
                            refund.reason());
            return new RefundResult(channelRefundId);
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            String channelRefundId =
                    alipay.tradeRefund(
                            account.channelAppId(),
                            resolveApiKey(account),
                            order.orderId(),
                            refund.refundId(),
                            refund.amountMinor(),
                            refund.reason());
            return new RefundResult(channelRefundId);
        }
        throw new IllegalArgumentException("channel refund supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public PrepayResult prepay(
            PaymentAccountAccess.Order order,
            PaymentAccountAccess.Account account,
            String buyerRef,
            String clientIp,
            String payMode) {
        if (account == null || order == null)
            throw new IllegalArgumentException("order and account are required");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new IllegalArgumentException("order must be ACCEPTED for prepay");
        String mode = PaymentPayModes.require(payMode);
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel))
            return prepayWechat(order, account, buyerRef, clientIp, mode);
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel))
            return prepayAlipay(order, account, buyerRef, mode);
        throw new IllegalArgumentException(
                "channel mode prepay supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public NotifyResult verifyNotify(PaymentAccountAccess.Account account, String rawBody) {
        if (account == null) throw new IllegalArgumentException("account is required");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            WechatPayV2Support.NotifyPayload payload =
                    wechat.verifyAndParseNotify(resolveApiKey(account), rawBody);
            return new NotifyResult(
                    payload.orderId(), payload.channelTradeId(),
                    payload.amountMinor(), payload.currency());
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            AlipayOpenApiSupport.NotifyPayload payload =
                    alipay.verifyAndParseNotify(resolveAlipayPublicKey(account), rawBody);
            return new NotifyResult(
                    payload.orderId(), payload.channelTradeId(),
                    payload.amountMinor(), payload.currency());
        }
        throw new IllegalArgumentException(
                "channel ingest-notify supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public ChargeCodeResult chargeCode(
            PaymentAccountAccess.Order order,
            PaymentAccountAccess.Account account,
            String authCode,
            String clientIp) {
        if (account == null || order == null)
            throw new IllegalArgumentException("order and account are required");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new IllegalArgumentException("order must be ACCEPTED for charge-code");
        if (authCode == null || authCode.isBlank())
            throw new IllegalArgumentException("authCode is required");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            WechatPayV2Support.MicropayResult result =
                    wechat.micropay(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            order.orderId(),
                            order.subject(),
                            (int) order.amountMinor(),
                            authCode,
                            clientIp);
            if (result.paid())
                return new ChargeCodeResult(true, false, result.channelTradeId(), null);
            return new ChargeCodeResult(false, true, null, result.pendingCode());
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            AlipayOpenApiSupport.BarcodePayResult result =
                    alipay.tradePay(
                            account.channelAppId(),
                            resolveApiKey(account),
                            account.notifyUrl(),
                            order.orderId(),
                            order.subject(),
                            order.amountMinor(),
                            authCode);
            if (result.paid())
                return new ChargeCodeResult(true, false, result.channelTradeId(), null);
            return new ChargeCodeResult(false, true, null, result.pendingCode());
        }
        throw new IllegalArgumentException(
                "channel charge-code supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public QueryOrderResult queryOrder(
            PaymentAccountAccess.Order order, PaymentAccountAccess.Account account) {
        if (account == null || order == null)
            throw new IllegalArgumentException("order and account are required");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new IllegalArgumentException("order must be ACCEPTED for sync-channel");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            WechatPayV2Support.OrderQueryResult result =
                    wechat.orderQuery(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            order.orderId());
            return new QueryOrderResult(
                    result.paid(), result.pending(), result.channelTradeId(), result.tradeState());
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            AlipayOpenApiSupport.TradeQueryResult result =
                    alipay.tradeQuery(
                            account.channelAppId(), resolveApiKey(account), order.orderId());
            return new QueryOrderResult(
                    result.paid(), result.pending(), result.channelTradeId(), result.tradeStatus());
        }
        throw new IllegalArgumentException(
                "channel sync-channel supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public void closeOrder(PaymentAccountAccess.Order order, PaymentAccountAccess.Account account) {
        if (account == null || order == null)
            throw new IllegalArgumentException("order and account are required");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new IllegalArgumentException("order must be ACCEPTED for close-channel");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            wechat.closeOrder(
                    account.channelAppId(),
                    account.merchantNo(),
                    resolveApiKey(account),
                    order.orderId());
            return;
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            alipay.tradeClose(account.channelAppId(), resolveApiKey(account), order.orderId());
            return;
        }
        throw new IllegalArgumentException(
                "channel close-channel supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public void cancelOrder(
            PaymentAccountAccess.Order order, PaymentAccountAccess.Account account) {
        if (account == null || order == null)
            throw new IllegalArgumentException("order and account are required");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new IllegalArgumentException("order must be ACCEPTED for cancel-channel");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            wechat.reverse(
                    account.channelAppId(),
                    account.merchantNo(),
                    resolveApiKey(account),
                    resolveWechatMerchantCert(account),
                    order.orderId());
            return;
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            alipay.tradeCancel(account.channelAppId(), resolveApiKey(account), order.orderId());
            return;
        }
        throw new IllegalArgumentException(
                "channel cancel-channel supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public QueryRefundResult queryRefund(
            PaymentAccountAccess.Refund refund,
            PaymentAccountAccess.Order order,
            PaymentAccountAccess.Account account) {
        if (account == null || order == null || refund == null)
            throw new IllegalArgumentException("refund, order and account are required");
        if (!PaymentCodes.REFUND_ACCEPTED.equals(refund.status()))
            throw new IllegalArgumentException("refund must be ACCEPTED for sync-channel");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            WechatPayV2Support.RefundQueryResult result =
                    wechat.refundQuery(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            refund.refundId());
            return new QueryRefundResult(
                    result.refunded(),
                    result.pending(),
                    result.channelRefundId(),
                    result.refundState());
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            AlipayOpenApiSupport.RefundQueryResult result =
                    alipay.tradeRefundQuery(
                            account.channelAppId(),
                            resolveApiKey(account),
                            order.orderId(),
                            refund.refundId());
            return new QueryRefundResult(
                    result.refunded(),
                    result.pending(),
                    result.channelRefundId(),
                    result.refundStatus());
        }
        throw new IllegalArgumentException(
                "channel refund sync-channel supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public DownloadBillResult downloadBill(
            PaymentAccountAccess.Account account, String billDate, String billType) {
        if (account == null) throw new IllegalArgumentException("account is required");
        if (billDate == null || billDate.isBlank())
            throw new IllegalArgumentException("billDate is required");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            WechatPayV2Support.BillDownloadResult result =
                    wechat.downloadBill(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            toWechatBillDate(billDate),
                            billType);
            return new DownloadBillResult(
                    result.delivery(), result.content(), null, result.billType());
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            AlipayOpenApiSupport.BillDownloadResult result =
                    alipay.billDownloadUrlQuery(
                            account.channelAppId(),
                            resolveApiKey(account),
                            billDate.trim(),
                            billType);
            return new DownloadBillResult(
                    result.delivery(), null, result.downloadUrl(), result.billType());
        }
        throw new IllegalArgumentException(
                "channel download-bill supports WECHAT|ALIPAY; got=" + channel);
    }

    @Override
    public DownloadBillResult downloadFundFlow(
            PaymentAccountAccess.Account account, String billDate, String billType) {
        if (account == null) throw new IllegalArgumentException("account is required");
        if (billDate == null || billDate.isBlank())
            throw new IllegalArgumentException("billDate is required");
        String channel = account.channel();
        if (PaymentCodes.CHANNEL_WECHAT.equals(channel)) {
            WechatPayV2Support.BillDownloadResult result =
                    wechat.downloadFundFlow(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            toWechatBillDate(billDate),
                            billType);
            return new DownloadBillResult(
                    result.delivery(), result.content(), null, result.billType());
        }
        if (PaymentCodes.CHANNEL_ALIPAY.equals(channel)) {
            String type =
                    (billType == null || billType.isBlank()) ? "signcustomer" : billType.trim();
            AlipayOpenApiSupport.BillDownloadResult result =
                    alipay.billDownloadUrlQuery(
                            account.channelAppId(), resolveApiKey(account), billDate.trim(), type);
            return new DownloadBillResult(
                    result.delivery(), null, result.downloadUrl(), result.billType());
        }
        throw new IllegalArgumentException(
                "channel download-fund-flow supports WECHAT|ALIPAY; got=" + channel);
    }

    static String toWechatBillDate(String billDate) {
        String trimmed = billDate.trim();
        if (trimmed.matches("\\d{8}")) return trimmed;
        if (trimmed.matches("\\d{4}-\\d{2}-\\d{2}")) return trimmed.replace("-", "");
        throw new IllegalArgumentException("billDate must be yyyy-MM-dd or yyyyMMdd");
    }

    private PrepayResult prepayWechat(
            PaymentAccountAccess.Order order,
            PaymentAccountAccess.Account account,
            String buyerRef,
            String clientIp,
            String payMode) {
        if (PaymentPayModes.isQr(payMode)) {
            WechatPayV2Support.NativeClientParams params =
                    wechat.nativePrepay(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            account.notifyUrl(),
                            order.orderId(),
                            order.subject(),
                            (int) order.amountMinor(),
                            clientIp);
            ObjectNode json = mapper.createObjectNode();
            json.put("codeUrl", params.codeUrl());
            json.put("tradeType", "NATIVE");
            return new PrepayResult(params.codeUrl(), json.toString());
        }
        if (PaymentPayModes.isH5(payMode)) {
            WechatPayV2Support.MwebClientParams params =
                    wechat.mwebPrepay(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            account.notifyUrl(),
                            order.orderId(),
                            order.subject(),
                            (int) order.amountMinor(),
                            clientIp);
            ObjectNode json = mapper.createObjectNode();
            json.put("mwebUrl", params.mwebUrl());
            json.put("tradeType", "MWEB");
            return new PrepayResult(params.mwebUrl(), json.toString());
        }
        if (PaymentPayModes.isApp(payMode)) {
            WechatPayV2Support.AppClientParams params =
                    wechat.appPrepay(
                            account.channelAppId(),
                            account.merchantNo(),
                            resolveApiKey(account),
                            account.notifyUrl(),
                            order.orderId(),
                            order.subject(),
                            (int) order.amountMinor(),
                            clientIp);
            ObjectNode json = mapper.createObjectNode();
            json.put("appId", params.appId());
            json.put("partnerId", params.partnerId());
            json.put("prepayId", params.prepayId());
            json.put("packageValue", params.packageValue());
            json.put("nonceStr", params.nonceStr());
            json.put("timeStamp", params.timeStamp());
            json.put("sign", params.sign());
            json.put("tradeType", "APP");
            return new PrepayResult(params.prepayId(), json.toString());
        }
        WechatPayV2Support.JsapiClientParams params =
                wechat.jsapiPrepay(
                        account.channelAppId(),
                        account.merchantNo(),
                        resolveApiKey(account),
                        account.notifyUrl(),
                        buyerRef,
                        order.orderId(),
                        order.subject(),
                        (int) order.amountMinor(),
                        clientIp);
        ObjectNode json = mapper.createObjectNode();
        json.put("appId", params.appId());
        json.put("timeStamp", params.timeStamp());
        json.put("nonceStr", params.nonceStr());
        json.put("package", params.packageValue());
        json.put("signType", params.signType());
        json.put("paySign", params.paySign());
        return new PrepayResult(params.prepayId(), json.toString());
    }

    private PrepayResult prepayAlipay(
            PaymentAccountAccess.Order order,
            PaymentAccountAccess.Account account,
            String buyerRef,
            String payMode) {
        if (PaymentPayModes.isQr(payMode)) {
            AlipayOpenApiSupport.QrClientParams params =
                    alipay.tradePrecreate(
                            account.channelAppId(),
                            resolveApiKey(account),
                            account.notifyUrl(),
                            order.orderId(),
                            order.subject(),
                            order.amountMinor());
            ObjectNode json = mapper.createObjectNode();
            json.put("qrCode", params.qrCode());
            json.put("tradeType", "PRECREATE");
            return new PrepayResult(params.qrCode(), json.toString());
        }
        if (PaymentPayModes.isH5(payMode)) {
            AlipayOpenApiSupport.WapClientParams params =
                    alipay.tradeWapPay(
                            account.channelAppId(),
                            resolveApiKey(account),
                            account.notifyUrl(),
                            order.orderId(),
                            order.subject(),
                            order.amountMinor());
            ObjectNode json = mapper.createObjectNode();
            json.put("payUrl", params.payUrl());
            json.put("tradeType", "WAP");
            return new PrepayResult(order.orderId(), json.toString());
        }
        if (PaymentPayModes.isApp(payMode)) {
            AlipayOpenApiSupport.AppPayClientParams params =
                    alipay.tradeAppPay(
                            account.channelAppId(),
                            resolveApiKey(account),
                            account.notifyUrl(),
                            order.orderId(),
                            order.subject(),
                            order.amountMinor());
            ObjectNode json = mapper.createObjectNode();
            json.put("orderString", params.orderString());
            json.put("tradeType", "APP");
            return new PrepayResult(order.orderId(), json.toString());
        }
        AlipayOpenApiSupport.MiniappClientParams params =
                alipay.tradeCreate(
                        account.channelAppId(),
                        resolveApiKey(account),
                        account.notifyUrl(),
                        buyerRef,
                        order.orderId(),
                        order.subject(),
                        order.amountMinor());
        ObjectNode json = mapper.createObjectNode();
        json.put("tradeNo", params.tradeNo());
        return new PrepayResult(params.tradeNo(), json.toString());
    }

    private String resolveApiKey(PaymentAccountAccess.Account account) {
        if (account.apiSecretRef() == null || account.apiSecretRef().isBlank())
            throw new IllegalArgumentException("apiSecretRef is required for channel execution");
        String key =
                secrets.resolvePlaintextForOwner(account.apiSecretRef(), account.ownerAppCode());
        if (key == null || key.isBlank())
            throw new IllegalStateException("api secret material is empty");
        return key;
    }

    private String resolveAlipayPublicKey(PaymentAccountAccess.Account account) {
        if (account.certificateSecretRef() == null || account.certificateSecretRef().isBlank())
            throw new IllegalArgumentException(
                    "certificateSecretRef (Alipay public key) is required for ALIPAY notify");
        String key =
                secrets.resolvePlaintextForOwner(
                        account.certificateSecretRef(), account.ownerAppCode());
        if (key == null || key.isBlank())
            throw new IllegalStateException("Alipay public key material is empty");
        return key;
    }

    private String resolveWechatMerchantCert(PaymentAccountAccess.Account account) {
        if (account.certificateSecretRef() == null || account.certificateSecretRef().isBlank())
            throw new IllegalArgumentException(
                    "certificateSecretRef (JSON certPem/keyPem) is required for WECHAT refund/cancel");
        String material =
                secrets.resolvePlaintextForOwner(
                        account.certificateSecretRef(), account.ownerAppCode());
        if (material == null || material.isBlank())
            throw new IllegalStateException("WeChat merchant cert material is empty");
        return material;
    }
}
