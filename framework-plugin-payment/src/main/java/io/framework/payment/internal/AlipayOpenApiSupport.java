package io.framework.payment.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 支付宝 OpenAPI：RSA2 签名 / trade.create / wap.pay / app.pay / trade.query / trade.close /
 * trade.cancel / bill.downloadurl.query / 异步通知验签（ADR-0088/0094/0095/0096/0097/0099）。
 * 不含密钥存储；调用方传入已解析的应用私钥与支付宝公钥。
 */
public final class AlipayOpenApiSupport {
    public static final String GATEWAY_URL = "https://openapi.alipay.com/gateway.do";
    private static final String METHOD_TRADE_CREATE = "alipay.trade.create";
    private static final String RESPONSE_CODE_SUCCESS = "10000";
    private static final String RESPONSE_CODE_BUYER_CONFIRM = "10003";
    private static final String SUB_CODE_TRADE_NOT_EXIST = "ACQ.TRADE_NOT_EXIST";
    private static final String SUB_CODE_TRADE_STATUS_ERROR = "ACQ.TRADE_STATUS_ERROR";
    private static final String SUB_CODE_TRADE_HAS_SUCCESS = "ACQ.TRADE_HAS_SUCCESS";
    private static final String SUB_CODE_REFUND_NOT_EXIST = "ACQ.REFUND_NOT_EXIST";
    private static final String TRADE_STATUS_SUCCESS = "TRADE_SUCCESS";
    private static final String TRADE_STATUS_FINISHED = "TRADE_FINISHED";
    private static final String TRADE_STATUS_WAIT_BUYER_PAY = "WAIT_BUYER_PAY";
    private static final String REFUND_STATUS_SUCCESS = "REFUND_SUCCESS";
    private static final String PARAM_SIGN = "sign";
    private static final String PARAM_SIGN_TYPE = "sign_type";
    private static final DateTimeFormatter TIMESTAMP =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient httpClient;
    private final String gatewayUrl;

    public AlipayOpenApiSupport() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(), GATEWAY_URL);
    }

    AlipayOpenApiSupport(HttpClient httpClient, String gatewayUrl) {
        this.httpClient = httpClient;
        this.gatewayUrl = gatewayUrl;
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
     * 查单结果（ADR-0094）。{@code paid=true} 时 {@code channelTradeId} 必填；
     * {@code pending=true} 表示等待买家付款。
     */
    public record TradeQueryResult(
        boolean paid,
        boolean pending,
        String channelTradeId,
        String tradeStatus
    ) {}

    /**
     * 退款查单结果（ADR-0098）。{@code refunded=true} 时 {@code channelRefundId} 必填；
     * {@code pending=true} 表示处理中。
     */
    public record RefundQueryResult(
        boolean refunded,
        boolean pending,
        String channelRefundId,
        String refundStatus
    ) {}

    /** 对账单下载结果（ADR-0099）。支付宝恒为 {@code delivery=URL}。 */
    public record BillDownloadResult(String delivery, String downloadUrl, String billType) {}

    /** @param amountMinor 来自 {@code total_amount}（元→分）；@param currency 缺省 CNY */
    public record NotifyPayload(
        String orderId,
        String channelTradeId,
        long amountMinor,
        String currency
    ) {}

    public MiniappClientParams tradeCreate(
        String appId,
        String appPrivateKeyPem,
        String notifyUrl,
        String buyerId,
        String outTradeNo,
        String subject,
        long amountMinor
    ) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(notifyUrl, "notifyUrl");
        require(buyerId, "buyerId");
        require(outTradeNo, "orderId");
        if (amountMinor < 1)
            throw new IllegalArgumentException("amountMinor must be >= 1");

        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("total_amount", formatYuan(amountMinor));
        biz.put("subject", blankTo(subject, "商品"));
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
        params.put("sign", signRsa2(params, appPrivateKeyPem));

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_create_response");
        if (response == null)
            response = root.get("error_response");
        requireAlipaySuccess(response, "支付宝下单失败");
        String tradeNo = text(response, "trade_no");
        if (tradeNo == null || tradeNo.isBlank())
            throw new IllegalStateException("支付宝下单未返回 trade_no");
        return new MiniappClientParams(tradeNo.trim());
    }

    /** {@code alipay.trade.precreate} 当面付主扫（ADR-0092）。 */
    public QrClientParams tradePrecreate(
        String appId,
        String appPrivateKeyPem,
        String notifyUrl,
        String outTradeNo,
        String subject,
        long amountMinor
    ) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(notifyUrl, "notifyUrl");
        require(outTradeNo, "orderId");
        if (amountMinor < 1)
            throw new IllegalArgumentException("amountMinor must be >= 1");

        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("total_amount", formatYuan(amountMinor));
        biz.put("subject", blankTo(subject, "商品"));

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
        params.put("sign", signRsa2(params, appPrivateKeyPem));

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_precreate_response");
        if (response == null)
            response = root.get("error_response");
        requireAlipaySuccess(response, "支付宝预下单失败");
        String qrCode = text(response, "qr_code");
        if (qrCode == null || qrCode.isBlank())
            throw new IllegalStateException("支付宝预下单未返回 qr_code");
        return new QrClientParams(qrCode.trim());
    }

    /**
     * {@code alipay.trade.wap.pay} 手机网站支付：本地签名拼串，返回跳转 URL（ADR-0097）。
     */
    public WapClientParams tradeWapPay(
        String appId,
        String appPrivateKeyPem,
        String notifyUrl,
        String outTradeNo,
        String subject,
        long amountMinor
    ) {
        TreeMap<String, String> params = buildClientPayParams(
            appId, appPrivateKeyPem, notifyUrl, outTradeNo, subject, amountMinor,
            "alipay.trade.wap.pay", "QUICK_WAP_WAY");
        return new WapClientParams(gatewayUrl + "?" + toOrderString(params));
    }

    /**
     * {@code alipay.trade.app.pay} App 支付：本地签名拼串，返回 orderString（ADR-0097）。
     */
    public AppPayClientParams tradeAppPay(
        String appId,
        String appPrivateKeyPem,
        String notifyUrl,
        String outTradeNo,
        String subject,
        long amountMinor
    ) {
        TreeMap<String, String> params = buildClientPayParams(
            appId, appPrivateKeyPem, notifyUrl, outTradeNo, subject, amountMinor,
            "alipay.trade.app.pay", "QUICK_MSECURITY_PAY");
        return new AppPayClientParams(toOrderString(params));
    }

    private TreeMap<String, String> buildClientPayParams(
        String appId,
        String appPrivateKeyPem,
        String notifyUrl,
        String outTradeNo,
        String subject,
        long amountMinor,
        String method,
        String productCode
    ) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(notifyUrl, "notifyUrl");
        require(outTradeNo, "orderId");
        if (amountMinor < 1)
            throw new IllegalArgumentException("amountMinor must be >= 1");

        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("total_amount", formatYuan(amountMinor));
        biz.put("subject", blankTo(subject, "商品"));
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
        params.put("sign", signRsa2(params, appPrivateKeyPem));
        return params;
    }

    static String toOrderString(TreeMap<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty())
                continue;
            if (sb.length() > 0)
                sb.append('&');
            sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                .append('=')
                .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    /** {@code alipay.trade.pay} 付款码被扫（ADR-0093）。 */
    public BarcodePayResult tradePay(
        String appId,
        String appPrivateKeyPem,
        String notifyUrl,
        String outTradeNo,
        String subject,
        long amountMinor,
        String authCode
    ) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(outTradeNo, "orderId");
        require(authCode, "authCode");
        if (amountMinor < 1)
            throw new IllegalArgumentException("amountMinor must be >= 1");

        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("scene", "bar_code");
        biz.put("auth_code", authCode.trim());
        biz.put("total_amount", formatYuan(amountMinor));
        biz.put("subject", blankTo(subject, "商品"));

        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", appId.trim());
        params.put("method", "alipay.trade.pay");
        params.put("format", "JSON");
        params.put("charset", "UTF-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", LocalDateTime.now().format(TIMESTAMP));
        params.put("version", "1.0");
        if (notifyUrl != null && !notifyUrl.isBlank())
            params.put("notify_url", notifyUrl.trim());
        try {
            params.put("biz_content", MAPPER.writeValueAsString(biz));
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot serialize biz_content", ex);
        }
        params.put("sign", signRsa2(params, appPrivateKeyPem));

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_pay_response");
        if (response == null)
            response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝付款码失败: empty response");
        String code = text(response, "code");
        String subCode = text(response, "sub_code");
        if (isSuccessfulResponse(code, subCode)) {
            String tradeNo = text(response, "trade_no");
            if (tradeNo == null || tradeNo.isBlank())
                throw new IllegalStateException("支付宝付款码成功但未返回 trade_no");
            return new BarcodePayResult(true, tradeNo.trim(), null);
        }
        // 等待买家付款：官方常见 code=10003
        if (RESPONSE_CODE_BUYER_CONFIRM.equals(code))
            return new BarcodePayResult(false, null, blankTo(subCode, RESPONSE_CODE_BUYER_CONFIRM));
        String detail = blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), blankTo(subCode, code)));
        throw new IllegalStateException("支付宝付款码支付失败: " + detail);
    }

    /** {@code alipay.trade.query} 查单（ADR-0094）。 */
    public TradeQueryResult tradeQuery(
        String appId,
        String appPrivateKeyPem,
        String outTradeNo
    ) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(outTradeNo, "orderId");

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

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_query_response");
        if (response == null)
            response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝查单失败: empty response");
        String code = text(response, "code");
        String subCode = text(response, "sub_code");
        if (SUB_CODE_TRADE_NOT_EXIST.equalsIgnoreCase(blankTo(subCode, "")))
            return new TradeQueryResult(false, false, null, "TRADE_NOT_EXIST");
        if (!isSuccessfulResponse(code, subCode)) {
            String detail = blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), blankTo(subCode, code)));
            throw new IllegalStateException("支付宝查单失败: " + detail);
        }
        String tradeStatus = text(response, "trade_status");
        if (TRADE_STATUS_SUCCESS.equalsIgnoreCase(tradeStatus)
            || TRADE_STATUS_FINISHED.equalsIgnoreCase(tradeStatus)) {
            String tradeNo = text(response, "trade_no");
            if (tradeNo == null || tradeNo.isBlank())
                throw new IllegalStateException("支付宝查单成功但未返回 trade_no");
            return new TradeQueryResult(true, false, tradeNo.trim(), tradeStatus.trim().toUpperCase(Locale.ROOT));
        }
        if (TRADE_STATUS_WAIT_BUYER_PAY.equalsIgnoreCase(tradeStatus))
            return new TradeQueryResult(false, true, null, TRADE_STATUS_WAIT_BUYER_PAY);
        return new TradeQueryResult(
            false, false, null,
            tradeStatus == null || tradeStatus.isBlank() ? "UNKNOWN" : tradeStatus.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * {@code alipay.trade.close} 关单（ADR-0095）。
     * 成功或交易不存在/已关闭视为可关；已支付抛错。
     */
    public void tradeClose(String appId, String appPrivateKeyPem, String outTradeNo) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(outTradeNo, "orderId");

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

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_close_response");
        if (response == null)
            response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝关单失败: empty response");
        String code = text(response, "code");
        String subCode = text(response, "sub_code");
        if (isSuccessfulResponse(code, subCode))
            return;
        if (SUB_CODE_TRADE_NOT_EXIST.equalsIgnoreCase(blankTo(subCode, ""))
            || SUB_CODE_TRADE_STATUS_ERROR.equalsIgnoreCase(blankTo(subCode, "")))
            return;
        if (SUB_CODE_TRADE_HAS_SUCCESS.equalsIgnoreCase(blankTo(subCode, "")))
            throw new IllegalStateException("支付宝订单已支付，请先 sync-channel");
        String detail = blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), blankTo(subCode, code)));
        throw new IllegalStateException("支付宝关单失败: " + detail);
    }

    /**
     * {@code alipay.trade.cancel} 支付中撤销（ADR-0096）。
     * 成功或不存在/已撤销视为可撤；已支付抛错。
     */
    public void tradeCancel(String appId, String appPrivateKeyPem, String outTradeNo) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(outTradeNo, "orderId");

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

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_cancel_response");
        if (response == null)
            response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝撤销失败: empty response");
        String code = text(response, "code");
        String subCode = text(response, "sub_code");
        if (isSuccessfulResponse(code, subCode))
            return;
        if (SUB_CODE_TRADE_NOT_EXIST.equalsIgnoreCase(blankTo(subCode, "")))
            return;
        if (SUB_CODE_TRADE_HAS_SUCCESS.equalsIgnoreCase(blankTo(subCode, "")))
            throw new IllegalStateException("支付宝订单已支付，请先 sync-channel");
        String detail = blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), blankTo(subCode, code)));
        throw new IllegalStateException("支付宝撤销失败: " + detail);
    }

    /**
     * {@code alipay.trade.fastpay.refund.query} 退款查单（ADR-0098）。
     */
    public RefundQueryResult tradeRefundQuery(
        String appId,
        String appPrivateKeyPem,
        String outTradeNo,
        String outRequestNo
    ) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(outTradeNo, "orderId");
        require(outRequestNo, "refundId");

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

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_fastpay_refund_query_response");
        if (response == null)
            response = root.get("error_response");
        if (response == null || response.isNull())
            throw new IllegalStateException("支付宝退款查单失败: empty response");
        String code = text(response, "code");
        String subCode = text(response, "sub_code");
        if (SUB_CODE_TRADE_NOT_EXIST.equalsIgnoreCase(blankTo(subCode, ""))
            || SUB_CODE_REFUND_NOT_EXIST.equalsIgnoreCase(blankTo(subCode, "")))
            return new RefundQueryResult(false, false, null, "REFUND_NOT_EXIST");
        if (!isSuccessfulResponse(code, subCode)) {
            String detail = blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), blankTo(subCode, code)));
            throw new IllegalStateException("支付宝退款查单失败: " + detail);
        }
        String refundStatus = text(response, "refund_status");
        if (REFUND_STATUS_SUCCESS.equalsIgnoreCase(refundStatus)) {
            String tradeNo = text(response, "trade_no");
            if (tradeNo == null || tradeNo.isBlank())
                tradeNo = outRequestNo.trim();
            return new RefundQueryResult(true, false, tradeNo.trim(), REFUND_STATUS_SUCCESS);
        }
        if (refundStatus == null || refundStatus.isBlank())
            return new RefundQueryResult(false, true, null, "PROCESSING");
        return new RefundQueryResult(false, false, null, refundStatus.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * {@code alipay.data.dataservice.bill.downloadurl.query} 对账单下载地址（ADR-0099）。
     *
     * @param billDate {@code yyyy-MM-dd}
     * @param billType 可空；默认 {@code trade}
     */
    public BillDownloadResult billDownloadUrlQuery(
        String appId,
        String appPrivateKeyPem,
        String billDate,
        String billType
    ) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(billDate, "billDate");
        String type = blankTo(billType, "trade").trim();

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

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_data_dataservice_bill_downloadurl_query_response");
        if (response == null)
            response = root.get("error_response");
        requireAlipaySuccess(response, "支付宝对账单下载失败");
        String downloadUrl = text(response, "bill_download_url");
        if (downloadUrl == null || downloadUrl.isBlank())
            throw new IllegalStateException("支付宝对账单下载失败: missing bill_download_url");
        return new BillDownloadResult("URL", downloadUrl.trim(), type);
    }

    /**
     * {@code alipay.trade.refund}。返回渠道退款凭证（优先 {@code trade_no}，否则 {@code out_request_no}）。
     */
    public String tradeRefund(
        String appId,
        String appPrivateKeyPem,
        String outTradeNo,
        String outRequestNo,
        long refundAmountMinor,
        String refundReason
    ) {
        require(appId, "channelAppId");
        require(appPrivateKeyPem, "appPrivateKey");
        require(outTradeNo, "orderId");
        require(outRequestNo, "refundId");
        if (refundAmountMinor < 1)
            throw new IllegalArgumentException("amountMinor must be >= 1");

        Map<String, Object> biz = new LinkedHashMap<>();
        biz.put("out_trade_no", outTradeNo.trim());
        biz.put("refund_amount", formatYuan(refundAmountMinor));
        biz.put("refund_reason", blankTo(refundReason, "订单退款"));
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

        JsonNode root = postForm(gatewayUrl, params);
        JsonNode response = root.get("alipay_trade_refund_response");
        if (response == null)
            response = root.get("error_response");
        requireAlipaySuccess(response, "支付宝退款失败");
        String tradeNo = text(response, "trade_no");
        if (tradeNo != null && !tradeNo.isBlank())
            return tradeNo.trim();
        return outRequestNo.trim();
    }

    public NotifyPayload verifyAndParseNotify(String alipayPublicKeyPem, String rawFormBody) {
        require(alipayPublicKeyPem, "alipayPublicKey");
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
        if (currency == null || currency.isBlank())
            currency = "CNY";
        return new NotifyPayload(
            orderId.trim(), tradeId.trim(), amountMinor, currency.trim().toUpperCase(Locale.ROOT));
    }

    static String signContent(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        new TreeMap<>(params).forEach((key, value) -> {
            if (PARAM_SIGN.equals(key) || PARAM_SIGN_TYPE.equals(key) || value == null || value.isEmpty())
                return;
            if (sb.length() > 0)
                sb.append('&');
            sb.append(key).append('=').append(value);
        });
        return sb.toString();
    }

    static Map<String, String> parseForm(String body) {
        Map<String, String> params = new TreeMap<>();
        for (String pair : body.trim().split("&")) {
            if (pair.isEmpty())
                continue;
            int eq = pair.indexOf('=');
            String key = decode(eq < 0 ? pair : pair.substring(0, eq));
            String value = eq < 0 ? "" : decode(pair.substring(eq + 1));
            if (!key.isEmpty())
                params.put(key, value);
        }
        return params;
    }

    static String signRsa2(TreeMap<String, String> params, String privateKeyMaterial) {
        String content = signContent(params);
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(loadPrivateKey(privateKeyMaterial));
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Alipay RSA2 sign failed: " + ex.getMessage(), ex);
        }
    }

    static boolean verifyRsa2(String content, String signBase64, String publicKeyMaterial) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(loadPublicKey(publicKeyMaterial));
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(signBase64));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            return false;
        }
    }

    static String formatYuan(long amountMinor) {
        return BigDecimal.valueOf(amountMinor, 2).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    static long parseYuanToMinor(String yuan) {
        if (yuan == null || yuan.isBlank())
            throw new IllegalArgumentException("yuan amount is required");
        try {
            BigDecimal value = new BigDecimal(yuan.trim()).setScale(2, RoundingMode.UNNECESSARY);
            if (value.signum() <= 0)
                throw new IllegalArgumentException("yuan amount must be > 0");
            return value.movePointRight(2).longValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid yuan amount: " + yuan, exception);
        }
    }

    static PrivateKey loadPrivateKey(String material) {
        byte[] decoded = decodeKeyBytes(material, "PRIVATE KEY", "RSA PRIVATE KEY");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(decoded));
        } catch (GeneralSecurityException pkcs8) {
            try {
                return KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(wrapPkcs1ToPkcs8(decoded)));
            } catch (GeneralSecurityException pkcs1) {
                throw new IllegalArgumentException(
                    "Invalid Alipay app private key: " + pkcs1.getMessage(), pkcs1);
            }
        }
    }

    static PublicKey loadPublicKey(String material) {
        byte[] decoded = decodeKeyBytes(material, "PUBLIC KEY", "RSA PUBLIC KEY");
        try {
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decoded));
        } catch (GeneralSecurityException ex) {
            throw new IllegalArgumentException("Invalid Alipay public key: " + ex.getMessage(), ex);
        }
    }

    private JsonNode postForm(String url, TreeMap<String, String> params) {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (body.length() > 0)
                body.append('&');
            body.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                .append('=')
                .append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), StandardCharsets.UTF_8));
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
            HttpResponse<String> response =
                httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new IllegalStateException("Alipay HTTP " + response.statusCode());
            return MAPPER.readTree(response.body());
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException)
                Thread.currentThread().interrupt();
            throw new IllegalStateException("Alipay HTTP call failed: " + ex.getMessage(), ex);
        }
    }

    private static void requireAlipaySuccess(JsonNode response, String message) {
        if (response == null || response.isNull())
            throw new IllegalStateException(message + ": empty response");
        String subCode = text(response, "sub_code");
        if (subCode != null && !subCode.isBlank()) {
            String detail = blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), subCode));
            throw new IllegalStateException(message + ": " + detail);
        }
        String code = text(response, "code");
        if (code != null && !code.isBlank() && !RESPONSE_CODE_SUCCESS.equals(code)) {
            String detail = blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), code));
            throw new IllegalStateException(message + ": " + detail);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static boolean isSuccessfulResponse(String code, String subCode) {
        return (subCode == null || subCode.isBlank())
            && (code == null || code.isBlank() || RESPONSE_CODE_SUCCESS.equals(code));
    }

    private static byte[] decodeKeyBytes(String material, String... pemLabels) {
        require(material, "keyMaterial");
        String trimmed = material.trim();
        if (trimmed.contains("BEGIN")) {
            for (String label : pemLabels) {
                String begin = "-----BEGIN " + label + "-----";
                String end = "-----END " + label + "-----";
                int start = trimmed.indexOf(begin);
                int stop = trimmed.indexOf(end);
                if (start >= 0 && stop > start) {
                    String b64 = trimmed.substring(start + begin.length(), stop)
                        .replaceAll("\\s+", "");
                    return Base64.getDecoder().decode(b64);
                }
            }
            throw new IllegalArgumentException("Unsupported PEM key label");
        }
        return Base64.getDecoder().decode(trimmed.replaceAll("\\s+", ""));
    }

    /**
     * 将 PKCS#1 RSAPrivateKey DER 包进 PKCS#8 PrivateKeyInfo（无第三方库）。
     */
    static byte[] wrapPkcs1ToPkcs8(byte[] pkcs1) {
        byte[] version = {0x02, 0x01, 0x00};
        byte[] algorithm = {
            0x30, 0x0d,
            0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x01,
            0x05, 0x00
        };
        byte[] octet = derOctetString(pkcs1);
        int len = version.length + algorithm.length + octet.length;
        byte[] seq = new byte[1 + derLengthSize(len) + len];
        int offset = 0;
        seq[offset++] = 0x30;
        offset += writeDerLength(seq, offset, len);
        System.arraycopy(version, 0, seq, offset, version.length);
        offset += version.length;
        System.arraycopy(algorithm, 0, seq, offset, algorithm.length);
        offset += algorithm.length;
        System.arraycopy(octet, 0, seq, offset, octet.length);
        return seq;
    }

    private static byte[] derOctetString(byte[] value) {
        byte[] out = new byte[1 + derLengthSize(value.length) + value.length];
        int offset = 0;
        out[offset++] = 0x04;
        offset += writeDerLength(out, offset, value.length);
        System.arraycopy(value, 0, out, offset, value.length);
        return out;
    }

    private static int derLengthSize(int length) {
        if (length < 0x80)
            return 1;
        if (length < 0x100)
            return 2;
        if (length < 0x10000)
            return 3;
        return 4;
    }

    private static int writeDerLength(byte[] out, int offset, int length) {
        if (length < 0x80) {
            out[offset] = (byte) length;
            return 1;
        }
        if (length < 0x100) {
            out[offset] = (byte) 0x81;
            out[offset + 1] = (byte) length;
            return 2;
        }
        if (length < 0x10000) {
            out[offset] = (byte) 0x82;
            out[offset + 1] = (byte) (length >> 8);
            out[offset + 2] = (byte) length;
            return 3;
        }
        out[offset] = (byte) 0x83;
        out[offset + 1] = (byte) (length >> 16);
        out[offset + 2] = (byte) (length >> 8);
        out[offset + 3] = (byte) length;
        return 4;
    }

    private static String decode(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return raw;
        }
    }

    private static void require(String value, String name) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(name + " is required");
    }

    private static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
