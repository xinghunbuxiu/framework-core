package io.framework.payment.internal;

import static io.framework.payment.internal.AlipayPrepayService.TIMESTAMP;
import static io.framework.payment.internal.AlipayProtocol.MAPPER;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.http.HttpClient;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 支付宝 OpenAPI：RSA2 签名 / trade.create / wap.pay / app.pay / trade.query / trade.close / trade.cancel
 * / bill.downloadurl.query / 异步通知验签（ADR-0088/0094/0095/0096/0097/0099）。 不含密钥存储；调用方传入已解析的应用私钥与支付宝公钥。
 */
public final class AlipayOpenApiSupport {

    public static final String GATEWAY_URL = "https://openapi.alipay.com/gateway.do";

    private static final String RESPONSE_CODE_BUYER_CONFIRM = "10003";

    private static final String SUB_CODE_TRADE_NOT_EXIST = "ACQ.TRADE_NOT_EXIST";

    private static final String SUB_CODE_TRADE_STATUS_ERROR = "ACQ.TRADE_STATUS_ERROR";

    private static final String SUB_CODE_TRADE_HAS_SUCCESS = "ACQ.TRADE_HAS_SUCCESS";

    private static final String SUB_CODE_REFUND_NOT_EXIST = "ACQ.REFUND_NOT_EXIST";

    private static final String TRADE_STATUS_SUCCESS = "TRADE_SUCCESS";

    private static final String TRADE_STATUS_FINISHED = "TRADE_FINISHED";

    private static final String TRADE_STATUS_WAIT_BUYER_PAY = "WAIT_BUYER_PAY";

    private static final String REFUND_STATUS_SUCCESS = "REFUND_SUCCESS";

    private final String gatewayUrl;

    public AlipayOpenApiSupport() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(), GATEWAY_URL);
    }

    AlipayOpenApiSupport(HttpClient httpClient, String gatewayUrl) {
        this.gatewayUrl = gatewayUrl;
        this.protocol = new AlipayProtocol(httpClient);
        this.prepay = new AlipayPrepayService(gatewayUrl, protocol);
    }

    public record MiniappClientParams(String tradeNo) {}

    public record QrClientParams(String qrCode) {}

    /** H5/WAP 跳转 URL（ADR-0097）。 */
    public record WapClientParams(String payUrl) {}

    /** 原生 APP 调起 orderString（ADR-0097）。 */
    public record AppPayClientParams(String orderString) {}

    /** {@code paid=false} 且 {@code pendingCode} 非空表示等待买家确认。 */
    public record BarcodePayResult(boolean paid, String channelTradeId, String pendingCode) {}

    /**
     * 查单结果（ADR-0094）。{@code paid=true} 时 {@code channelTradeId} 必填； {@code pending=true} 表示等待买家付款。
     */
    public record TradeQueryResult(
            boolean paid, boolean pending, String channelTradeId, String tradeStatus) {}

    /**
     * 退款查单结果（ADR-0098）。{@code refunded=true} 时 {@code channelRefundId} 必填； {@code pending=true}
     * 表示处理中。
     */
    public record RefundQueryResult(
            boolean refunded, boolean pending, String channelRefundId, String refundStatus) {}

    /** 对账单下载结果（ADR-0099）。支付宝恒为 {@code delivery=URL}。 */
    public record BillDownloadResult(String delivery, String downloadUrl, String billType) {}

    /**
     * @param amountMinor 来自 {@code total_amount}（元→分）；@param currency 缺省 CNY
     */
    public record NotifyPayload(
            String orderId, String channelTradeId, long amountMinor, String currency) {}

    public MiniappClientParams tradeCreate(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String buyerId,
            String outTradeNo,
            String subject,
            long amountMinor) {
        return prepay.tradeCreate(
                appId, appPrivateKeyPem, notifyUrl, buyerId, outTradeNo, subject, amountMinor);
    }

    /** {@code alipay.trade.precreate} 当面付主扫（ADR-0092）。 */
    public QrClientParams tradePrecreate(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String outTradeNo,
            String subject,
            long amountMinor) {
        return prepay.tradePrecreate(
                appId, appPrivateKeyPem, notifyUrl, outTradeNo, subject, amountMinor);
    }

    /** {@code alipay.trade.wap.pay} 手机网站支付：本地签名拼串，返回跳转 URL（ADR-0097）。 */
    public WapClientParams tradeWapPay(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String outTradeNo,
            String subject,
            long amountMinor) {
        return prepay.tradeWapPay(
                appId, appPrivateKeyPem, notifyUrl, outTradeNo, subject, amountMinor);
    }

    /** {@code alipay.trade.app.pay} App 支付：本地签名拼串，返回 orderString（ADR-0097）。 */
    public AppPayClientParams tradeAppPay(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String outTradeNo,
            String subject,
            long amountMinor) {
        return prepay.tradeAppPay(
                appId, appPrivateKeyPem, notifyUrl, outTradeNo, subject, amountMinor);
    }

    static String toOrderString(TreeMap<String, String> params) {
        return AlipayProtocol.toOrderString(params);
    }

    /** {@code alipay.trade.pay} 付款码被扫（ADR-0093）。 */
    public BarcodePayResult tradePay(
            String appId,
            String appPrivateKeyPem,
            String notifyUrl,
            String outTradeNo,
            String subject,
            long amountMinor,
            String authCode) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(outTradeNo, "orderId");
        AlipayProtocol.require(authCode, "authCode");
        if (amountMinor < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("scene", "bar_code");
        biz.put("auth_code", authCode.trim());
        biz.put("total_amount", formatYuan(amountMinor));
        biz.put("subject", AlipayProtocol.blankTo(subject, "商品"));
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.trade.pay");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        if (notifyUrl != null && !notifyUrl.isBlank()) params.put("notify_url", notifyUrl.trim());
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_pay_response");
        if (response == null) response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝付款码失败: empty response");
        String code = AlipayProtocol.text(response, "code");
        String subCode = AlipayProtocol.text(response, "sub_code");
        if (AlipayProtocol.isSuccessfulResponse(code, subCode)) {
            String tradeNo = AlipayProtocol.text(response, "trade_no");
            if (tradeNo == null || tradeNo.isBlank())
                throw new IllegalStateException("支付宝付款码成功但未返回 trade_no");
            return new BarcodePayResult(true, tradeNo.trim(), null);
        }
        // 等待买家付款：官方常见 code=10003
        if (RESPONSE_CODE_BUYER_CONFIRM.equals(code))
            return new BarcodePayResult(
                    false, null, AlipayProtocol.blankTo(subCode, RESPONSE_CODE_BUYER_CONFIRM));
        String detail =
                AlipayProtocol.blankTo(
                        AlipayProtocol.text(response, "sub_msg"),
                        AlipayProtocol.blankTo(
                                AlipayProtocol.text(response, "msg"),
                                AlipayProtocol.blankTo(subCode, code)));
        throw new IllegalStateException("支付宝付款码支付失败: " + detail);
    }

    /** {@code alipay.trade.query} 查单（ADR-0094）。 */
    public TradeQueryResult tradeQuery(String appId, String appPrivateKeyPem, String outTradeNo) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(outTradeNo, "orderId");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.trade.query");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_query_response");
        if (response == null) response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝查单失败: empty response");
        String code = AlipayProtocol.text(response, "code");
        String subCode = AlipayProtocol.text(response, "sub_code");
        if (SUB_CODE_TRADE_NOT_EXIST.equalsIgnoreCase(AlipayProtocol.blankTo(subCode, "")))
            return new TradeQueryResult(false, false, null, "TRADE_NOT_EXIST");
        if (!AlipayProtocol.isSuccessfulResponse(code, subCode)) {
            String detail =
                    AlipayProtocol.blankTo(
                            AlipayProtocol.text(response, "sub_msg"),
                            AlipayProtocol.blankTo(
                                    AlipayProtocol.text(response, "msg"),
                                    AlipayProtocol.blankTo(subCode, code)));
            throw new IllegalStateException("支付宝查单失败: " + detail);
        }
        String tradeStatus = AlipayProtocol.text(response, "trade_status");
        if (TRADE_STATUS_SUCCESS.equalsIgnoreCase(tradeStatus)
                || TRADE_STATUS_FINISHED.equalsIgnoreCase(tradeStatus)) {
            String tradeNo = AlipayProtocol.text(response, "trade_no");
            if (tradeNo == null || tradeNo.isBlank())
                throw new IllegalStateException("支付宝查单成功但未返回 trade_no");
            return new TradeQueryResult(
                    true, false, tradeNo.trim(), tradeStatus.trim().toUpperCase(Locale.ROOT));
        }
        if (TRADE_STATUS_WAIT_BUYER_PAY.equalsIgnoreCase(tradeStatus))
            return new TradeQueryResult(false, true, null, TRADE_STATUS_WAIT_BUYER_PAY);
        return new TradeQueryResult(
                false,
                false,
                null,
                tradeStatus == null || tradeStatus.isBlank()
                        ? "UNKNOWN"
                        : tradeStatus.trim().toUpperCase(Locale.ROOT));
    }

    /** {@code alipay.trade.close} 关单（ADR-0095）。 成功或交易不存在/已关闭视为可关；已支付抛错。 */
    public void tradeClose(String appId, String appPrivateKeyPem, String outTradeNo) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(outTradeNo, "orderId");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.trade.close");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_close_response");
        if (response == null) response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝关单失败: empty response");
        String code = AlipayProtocol.text(response, "code");
        String subCode = AlipayProtocol.text(response, "sub_code");
        if (AlipayProtocol.isSuccessfulResponse(code, subCode)) return;
        if (SUB_CODE_TRADE_NOT_EXIST.equalsIgnoreCase(AlipayProtocol.blankTo(subCode, ""))
                || SUB_CODE_TRADE_STATUS_ERROR.equalsIgnoreCase(
                        AlipayProtocol.blankTo(subCode, ""))) return;
        if (SUB_CODE_TRADE_HAS_SUCCESS.equalsIgnoreCase(AlipayProtocol.blankTo(subCode, "")))
            throw new IllegalStateException("支付宝订单已支付，请先 sync-channel");
        String detail =
                AlipayProtocol.blankTo(
                        AlipayProtocol.text(response, "sub_msg"),
                        AlipayProtocol.blankTo(
                                AlipayProtocol.text(response, "msg"),
                                AlipayProtocol.blankTo(subCode, code)));
        throw new IllegalStateException("支付宝关单失败: " + detail);
    }

    /** {@code alipay.trade.cancel} 支付中撤销（ADR-0096）。 成功或不存在/已撤销视为可撤；已支付抛错。 */
    public void tradeCancel(String appId, String appPrivateKeyPem, String outTradeNo) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(outTradeNo, "orderId");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.trade.cancel");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_cancel_response");
        if (response == null) response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝撤销失败: empty response");
        String code = AlipayProtocol.text(response, "code");
        String subCode = AlipayProtocol.text(response, "sub_code");
        if (AlipayProtocol.isSuccessfulResponse(code, subCode)) return;
        if (SUB_CODE_TRADE_NOT_EXIST.equalsIgnoreCase(AlipayProtocol.blankTo(subCode, ""))) return;
        if (SUB_CODE_TRADE_HAS_SUCCESS.equalsIgnoreCase(AlipayProtocol.blankTo(subCode, "")))
            throw new IllegalStateException("支付宝订单已支付，请先 sync-channel");
        String detail =
                AlipayProtocol.blankTo(
                        AlipayProtocol.text(response, "sub_msg"),
                        AlipayProtocol.blankTo(
                                AlipayProtocol.text(response, "msg"),
                                AlipayProtocol.blankTo(subCode, code)));
        throw new IllegalStateException("支付宝撤销失败: " + detail);
    }

    /** {@code alipay.trade.fastpay.refund.query} 退款查单（ADR-0098）。 */
    public RefundQueryResult tradeRefundQuery(
            String appId, String appPrivateKeyPem, String outTradeNo, String outRequestNo) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(outTradeNo, "orderId");
        AlipayProtocol.require(outRequestNo, "refundId");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("out_request_no", outRequestNo.trim());
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.trade.fastpay.refund.query");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_fastpay_refund_query_response");
        if (response == null) response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝退款查单失败: empty response");
        String code = AlipayProtocol.text(response, "code");
        String subCode = AlipayProtocol.text(response, "sub_code");
        if (SUB_CODE_TRADE_NOT_EXIST.equalsIgnoreCase(AlipayProtocol.blankTo(subCode, ""))
                || SUB_CODE_REFUND_NOT_EXIST.equalsIgnoreCase(AlipayProtocol.blankTo(subCode, "")))
            return new RefundQueryResult(false, false, null, "REFUND_NOT_EXIST");
        if (!AlipayProtocol.isSuccessfulResponse(code, subCode)) {
            String detail =
                    AlipayProtocol.blankTo(
                            AlipayProtocol.text(response, "sub_msg"),
                            AlipayProtocol.blankTo(
                                    AlipayProtocol.text(response, "msg"),
                                    AlipayProtocol.blankTo(subCode, code)));
            throw new IllegalStateException("支付宝退款查单失败: " + detail);
        }
        String refundStatus = AlipayProtocol.text(response, "refund_status");
        if (REFUND_STATUS_SUCCESS.equalsIgnoreCase(refundStatus)) {
            String tradeNo = AlipayProtocol.text(response, "trade_no");
            if (tradeNo == null || tradeNo.isBlank()) tradeNo = outRequestNo.trim();
            return new RefundQueryResult(true, false, tradeNo.trim(), REFUND_STATUS_SUCCESS);
        }
        if (refundStatus == null || refundStatus.isBlank())
            return new RefundQueryResult(false, true, null, "PROCESSING");
        return new RefundQueryResult(
                false, false, null, refundStatus.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * {@code alipay.data.dataservice.bill.downloadurl.query} 对账单下载地址（ADR-0099）。
     *
     * @param billDate {@code yyyy-MM-dd}
     * @param billType 可空；默认 {@code trade}
     */
    public BillDownloadResult billDownloadUrlQuery(
            String appId, String appPrivateKeyPem, String billDate, String billType) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(billDate, "billDate");
        String type = AlipayProtocol.blankTo(billType, "trade").trim();
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("bill_type", type);
        biz.put("bill_date", billDate.trim());
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.data.dataservice.bill.downloadurl.query");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_data_dataservice_bill_downloadurl_query_response");
        if (response == null) response = root.get("error_response");
        AlipayProtocol.requireAlipaySuccess(response, "支付宝对账单下载失败");
        String downloadUrl = AlipayProtocol.text(response, "bill_download_url");
        if (downloadUrl == null || downloadUrl.isBlank())
            throw new IllegalStateException("支付宝对账单下载失败: missing bill_download_url");
        return new BillDownloadResult("URL", downloadUrl.trim(), type);
    }

    /** {@code alipay.trade.refund}。返回渠道退款凭证（优先 {@code trade_no}，否则 {@code out_request_no}）。 */
    public String tradeRefund(
            String appId,
            String appPrivateKeyPem,
            String outTradeNo,
            String outRequestNo,
            long refundAmountMinor,
            String refundReason) {
        AlipayProtocol.require(appId, "channelAppId");
        AlipayProtocol.require(appPrivateKeyPem, "appPrivateKey");
        AlipayProtocol.require(outTradeNo, "orderId");
        AlipayProtocol.require(outRequestNo, "refundId");
        if (refundAmountMinor < 1) throw new IllegalArgumentException("amountMinor must be >= 1");
        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("refund_amount", formatYuan(refundAmountMinor));
        biz.put("refund_reason", AlipayProtocol.blankTo(refundReason, "订单退款"));
        biz.put("out_request_no", outRequestNo.trim());
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.trade.refund");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", signRsa2(params, appPrivateKeyPem));
        JsonNode root = protocol.postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_refund_response");
        if (response == null) response = root.get("error_response");
        AlipayProtocol.requireAlipaySuccess(response, "支付宝退款失败");
        String tradeNo = AlipayProtocol.text(response, "trade_no");
        if (tradeNo != null && !tradeNo.isBlank()) return tradeNo.trim();
        return outRequestNo.trim();
    }

    public NotifyPayload verifyAndParseNotify(String alipayPublicKeyPem, String rawFormBody) {
        AlipayProtocol.require(alipayPublicKeyPem, "alipayPublicKey");
        if (rawFormBody == null || rawFormBody.isBlank())
            throw new IllegalArgumentException("rawBody is required");
        Map<String, String> params = parseForm(rawFormBody);
        String sign = params.get("sign");
        if (sign == null || sign.isBlank())
            throw new IllegalArgumentException("notify missing sign");
        String content = signContent(params);
        if (!verifyRsa2(content, sign.trim(), alipayPublicKeyPem))
            throw new IllegalArgumentException("Alipay notify signature mismatch");
        String status = params.get("trade_status");
        if (!TRADE_STATUS_SUCCESS.equals(status) && !TRADE_STATUS_FINISHED.equals(status))
            throw new IllegalArgumentException("Alipay notify not paid: trade_status=" + status);
        String orderId = params.get("out_trade_no");
        String tradeId = params.get("trade_no");
        if (orderId == null || orderId.isBlank() || tradeId == null || tradeId.isBlank())
            throw new IllegalArgumentException("Alipay notify missing out_trade_no/trade_no");
        String totalAmount = params.get("total_amount");
        if (totalAmount == null || totalAmount.isBlank())
            throw new IllegalArgumentException("Alipay notify missing total_amount");
        long amountMinor = parseYuanToMinor(totalAmount.trim());
        String currency = params.get("currency");
        if (currency == null || currency.isBlank()) currency = "CNY";
        return new NotifyPayload(
                orderId.trim(),
                tradeId.trim(),
                amountMinor,
                currency.trim().toUpperCase(Locale.ROOT));
    }

    static String signContent(Map<String, String> params) {
        return AlipayProtocol.signContent(params);
    }

    static Map<String, String> parseForm(String body) {
        return AlipayProtocol.parseForm(body);
    }

    static String signRsa2(TreeMap<String, String> params, String privateKeyMaterial) {
        return AlipayProtocol.signRsa2(params, privateKeyMaterial);
    }

    static boolean verifyRsa2(String content, String signBase64, String publicKeyMaterial) {
        return AlipayProtocol.verifyRsa2(content, signBase64, publicKeyMaterial);
    }

    static String formatYuan(long amountMinor) {
        return AlipayProtocol.formatYuan(amountMinor);
    }

    static long parseYuanToMinor(String yuan) {
        return AlipayProtocol.parseYuanToMinor(yuan);
    }

    static PrivateKey loadPrivateKey(String material) {
        return AlipayProtocol.loadPrivateKey(material);
    }

    static PublicKey loadPublicKey(String material) {
        return AlipayProtocol.loadPublicKey(material);
    }

    /** 将 PKCS#1 RSAPrivateKey DER 包进 PKCS#8 PrivateKeyInfo（无第三方库）。 */
    static byte[] wrapPkcs1ToPkcs8(byte[] pkcs1) {
        return AlipayProtocol.wrapPkcs1ToPkcs8(pkcs1);
    }

    private final AlipayProtocol protocol;

    private final AlipayPrepayService prepay;
}
