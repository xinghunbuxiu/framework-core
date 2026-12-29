package io.framework.payment.internal;

import static io.framework.payment.internal.AlipayProtocol.MAPPER;

import com.fasterxml.jackson.databind.JsonNode;
import io.framework.payment.internal.AlipayOpenApiSupport.AppPayClientParams;
import io.framework.payment.internal.AlipayOpenApiSupport.MiniappClientParams;
import io.framework.payment.internal.AlipayOpenApiSupport.QrClientParams;
import io.framework.payment.internal.AlipayOpenApiSupport.WapClientParams;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Builds Alipay prepay requests and client invocation parameters. Shares the channel protocol
 * transport without owning order persistence.
 */
final class AlipayPrepayService {

    AlipayPrepayService(String gatewayUrl, AlipayProtocol protocol) {
        this.gatewayUrl = gatewayUrl;
        this.protocol = protocol;
    }

    static final String METHOD_TRADE_CREATE = "alipay.trade.create";

    static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final String gatewayUrl;

    private final AlipayProtocol protocol;

    MiniappClientParams tradeCreate(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String buyerId,
            String outTradeNo,
            String subject,
            long amountMinor) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(notifyUrl, "notifyUrl");
        AlipayProtocol.require(buyerId, "buyerId");
        AlipayProtocol.require(outTradeNo, "orderId");
        if (amountMinor < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("total_amount", AlipayOpenApiSupport.formatYuan(amountMinor));
        biz.put("subject", AlipayProtocol.blankTo(subject, "商品"));
        biz.put("buyer_id", buyerId.trim());
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", METHOD_TRADE_CREATE);
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        params.put("notify_url", notifyUrl.trim());
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", AlipayOpenApiSupport.signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_create_response");
        if (response == null) response = root.get("error_response");
        AlipayProtocol.requireAlipaySuccess(response, "支付宝下单失败");
        String tradeNo = AlipayProtocol.text(response, "trade_no");
        if (tradeNo == null || tradeNo.isBlank())
            throw new IllegalStateException("支付宝下单未返回 trade_no");
        return new MiniappClientParams(tradeNo.trim());
    }

    /** {@code alipay.trade.precreate} 当面付主扫（ADR-0092）。 */
    QrClientParams tradePrecreate(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String outTradeNo,
            String subject,
            long amountMinor) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(notifyUrl, "notifyUrl");
        AlipayProtocol.require(outTradeNo, "orderId");
        if (amountMinor < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("total_amount", AlipayOpenApiSupport.formatYuan(amountMinor));
        biz.put("subject", AlipayProtocol.blankTo(subject, "商品"));
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.trade.precreate");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        params.put("notify_url", notifyUrl.trim());
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", AlipayOpenApiSupport.signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_precreate_response");
        if (response == null) response = root.get("error_response");
        AlipayProtocol.requireAlipaySuccess(response, "支付宝预下单失败");
        String qrCode = AlipayProtocol.text(response, "qr_code");
        if (qrCode == null || qrCode.isBlank())
            throw new IllegalStateException("支付宝预下单未返回 qr_code");
        return new QrClientParams(qrCode.trim());
    }

    /** {@code alipay.trade.wap.pay} 手机网站支付：本地签名拼串，返回跳转 URL（ADR-0097）。 */
    WapClientParams tradeWapPay(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String outTradeNo,
            String subject,
            long amountMinor) {
        TreeMap<String, String> params =
                buildClientPayParams(
                        appId,
                        appPrivateKeyPem,
                        notifyUrl,
                        outTradeNo,
                        subject,
                        amountMinor,
                        "alipay.trade.wap.pay",
                        "QUICK_WAP_WAY");
        return new WapClientParams(gatewayUrl + "?" + AlipayOpenApiSupport.toOrderString(params));
    }

    /** {@code alipay.trade.app.pay} App 支付：本地签名拼串，返回 orderString（ADR-0097）。 */
    AppPayClientParams tradeAppPay(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String outTradeNo,
            String subject,
            long amountMinor) {
        TreeMap<String, String> params =
                buildClientPayParams(
                        appId,
                        appPrivateKeyPem,
                        notifyUrl,
                        outTradeNo,
                        subject,
                        amountMinor,
                        "alipay.trade.app.pay",
                        "QUICK_MSECURITY_PAY");
        return new AppPayClientParams(AlipayOpenApiSupport.toOrderString(params));
    }

    TreeMap<String, String> buildClientPayParams(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String outTradeNo,
            String subject,
            long amountMinor,
            String method,
            String productCode) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(notifyUrl, "notifyUrl");
        AlipayProtocol.require(outTradeNo, "orderId");
        if (amountMinor < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("total_amount", AlipayOpenApiSupport.formatYuan(amountMinor));
        biz.put("subject", AlipayProtocol.blankTo(subject, "商品"));
        biz.put("product_code", productCode);
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", method);
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        params.put("notify_url", notifyUrl.trim());
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", AlipayOpenApiSupport.signRsa2(params, appPrivateKeyPem));
        return params;
    }
}
