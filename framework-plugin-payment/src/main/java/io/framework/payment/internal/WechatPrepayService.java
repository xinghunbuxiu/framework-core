package io.framework.payment.internal;

import io.framework.payment.internal.WechatPayV2Support.AppClientParams;
import io.framework.payment.internal.WechatPayV2Support.JsapiClientParams;
import io.framework.payment.internal.WechatPayV2Support.MwebClientParams;
import io.framework.payment.internal.WechatPayV2Support.NativeClientParams;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Builds WeChat prepay requests and client invocation parameters. Shares the channel protocol
 * transport without owning order persistence.
 */
final class WechatPrepayService {

    WechatPrepayService(String unifiedOrderUrl, WechatPayV2Protocol protocol) {
        this.unifiedOrderUrl = unifiedOrderUrl;
        this.protocol = protocol;
    }

    private final String unifiedOrderUrl;

    private final WechatPayV2Protocol protocol;

    JsapiClientParams jsapiPrepay(
            String appId,
            String mchId,
            String apiKey,
            String notifyUrl,
            String openId,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String clientIp) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(notifyUrl, "notifyUrl");
        WechatPayV2Protocol.require(openId, "openId");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        if (totalFeeFen < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> order = new TreeMap<>();
        order.put("appid", appId.trim());
        order.put("mch_id", mchId.trim());
        order.put("nonce_str", nonce);
        order.put("body", WechatPayV2Protocol.blankTo(body, "商品"));
        order.put("out_trade_no", outTradeNo.trim());
        order.put("total_fee", String.valueOf(totalFeeFen));
        order.put("spbill_create_ip", WechatPayV2Protocol.blankTo(clientIp, "127.0.0.1"));
        order.put("notify_url", notifyUrl.trim());
        order.put("trade_type", "JSAPI");
        order.put("openid", openId.trim());
        order.put("sign", WechatPayV2Support.signMd5(order, apiKey));
        Map<String, String> response =
                protocol.postXml(unifiedOrderUrl, WechatPayV2Support.toXml(order));
        WechatPayV2Protocol.requireWechatSuccess(response, "微信统一下单失败");
        String prepayId = response.get("prepay_id");
        if (prepayId == null || prepayId.isBlank())
            throw new IllegalStateException("微信统一下单未返回 prepay_id");
        String timeStamp = String.valueOf(System.currentTimeMillis() / 1000);
        String payNonce = UUID.randomUUID().toString().replace("-", "");
        String packageValue = "prepay_id=" + prepayId;
        TreeMap<String, String> pay = new TreeMap<>();
        pay.put("appId", appId.trim());
        pay.put("timeStamp", timeStamp);
        pay.put("nonceStr", payNonce);
        pay.put("package", packageValue);
        pay.put("signType", "MD5");
        String paySign = WechatPayV2Support.signMd5(pay, apiKey);
        return new JsapiClientParams(
                appId.trim(), timeStamp, payNonce, packageValue, "MD5", paySign, prepayId);
    }

    /** 微信 NATIVE（主扫）：返回 {@code code_url}（ADR-0092）。 */
    NativeClientParams nativePrepay(
            String appId,
            String mchId,
            String apiKey,
            String notifyUrl,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String clientIp) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(notifyUrl, "notifyUrl");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        if (totalFeeFen < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> order = new TreeMap<>();
        order.put("appid", appId.trim());
        order.put("mch_id", mchId.trim());
        order.put("nonce_str", nonce);
        order.put("body", WechatPayV2Protocol.blankTo(body, "商品"));
        order.put("out_trade_no", outTradeNo.trim());
        order.put("total_fee", String.valueOf(totalFeeFen));
        order.put("spbill_create_ip", WechatPayV2Protocol.blankTo(clientIp, "127.0.0.1"));
        order.put("notify_url", notifyUrl.trim());
        order.put("trade_type", "NATIVE");
        order.put("product_id", outTradeNo.trim());
        order.put("sign", WechatPayV2Support.signMd5(order, apiKey));
        Map<String, String> response =
                protocol.postXml(unifiedOrderUrl, WechatPayV2Support.toXml(order));
        WechatPayV2Protocol.requireWechatSuccess(response, "微信 Native 下单失败");
        String codeUrl = response.get("code_url");
        if (codeUrl == null || codeUrl.isBlank())
            throw new IllegalStateException("微信 Native 下单未返回 code_url");
        return new NativeClientParams(codeUrl.trim());
    }

    /** 微信 H5（MWEB）：返回 {@code mweb_url}（ADR-0097）。 */
    MwebClientParams mwebPrepay(
            String appId,
            String mchId,
            String apiKey,
            String notifyUrl,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String clientIp) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(notifyUrl, "notifyUrl");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        if (totalFeeFen < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> order = new TreeMap<>();
        order.put("appid", appId.trim());
        order.put("mch_id", mchId.trim());
        order.put("nonce_str", nonce);
        order.put("body", WechatPayV2Protocol.blankTo(body, "商品"));
        order.put("out_trade_no", outTradeNo.trim());
        order.put("total_fee", String.valueOf(totalFeeFen));
        order.put("spbill_create_ip", WechatPayV2Protocol.blankTo(clientIp, "127.0.0.1"));
        order.put("notify_url", notifyUrl.trim());
        order.put("trade_type", "MWEB");
        order.put("sign", WechatPayV2Support.signMd5(order, apiKey));
        Map<String, String> response =
                protocol.postXml(unifiedOrderUrl, WechatPayV2Support.toXml(order));
        WechatPayV2Protocol.requireWechatSuccess(response, "微信 H5 下单失败");
        String mwebUrl = response.get("mweb_url");
        if (mwebUrl == null || mwebUrl.isBlank())
            throw new IllegalStateException("微信 H5 下单未返回 mweb_url");
        return new MwebClientParams(mwebUrl.trim());
    }

    /** 微信 APP 调起参数（ADR-0097）。 */
    AppClientParams appPrepay(
            String appId,
            String mchId,
            String apiKey,
            String notifyUrl,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String clientIp) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(notifyUrl, "notifyUrl");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        if (totalFeeFen < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> order = new TreeMap<>();
        order.put("appid", appId.trim());
        order.put("mch_id", mchId.trim());
        order.put("nonce_str", nonce);
        order.put("body", WechatPayV2Protocol.blankTo(body, "商品"));
        order.put("out_trade_no", outTradeNo.trim());
        order.put("total_fee", String.valueOf(totalFeeFen));
        order.put("spbill_create_ip", WechatPayV2Protocol.blankTo(clientIp, "127.0.0.1"));
        order.put("notify_url", notifyUrl.trim());
        order.put("trade_type", "APP");
        order.put("sign", WechatPayV2Support.signMd5(order, apiKey));
        Map<String, String> response =
                protocol.postXml(unifiedOrderUrl, WechatPayV2Support.toXml(order));
        WechatPayV2Protocol.requireWechatSuccess(response, "微信 APP 下单失败");
        String prepayId = response.get("prepay_id");
        if (prepayId == null || prepayId.isBlank())
            throw new IllegalStateException("微信 APP 下单未返回 prepay_id");
        String timeStamp = String.valueOf(System.currentTimeMillis() / 1000);
        String payNonce = UUID.randomUUID().toString().replace("-", "");
        String packageValue = "Sign=WXPay";
        TreeMap<String, String> pay = new TreeMap<>();
        pay.put("appid", appId.trim());
        pay.put("partnerid", mchId.trim());
        pay.put("prepayid", prepayId.trim());
        pay.put("package", packageValue);
        pay.put("noncestr", payNonce);
        pay.put("timestamp", timeStamp);
        String sign = WechatPayV2Support.signMd5(pay, apiKey);
        return new AppClientParams(
                appId.trim(),
                mchId.trim(),
                prepayId.trim(),
                packageValue,
                payNonce,
                timeStamp,
                sign);
    }
}
