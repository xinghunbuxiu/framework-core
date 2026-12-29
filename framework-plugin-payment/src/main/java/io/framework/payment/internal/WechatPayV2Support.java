package io.framework.payment.internal;

import static io.framework.payment.internal.WechatPayV2Protocol.RESPONSE_SUCCESS;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 微信支付 API v2：签名 / XML / unifiedorder / micropay / orderquery / closeorder / reverse / 退款 /
 * 回调验签（ADR-0087/0089/0093/0094/0095/0096）。不含密钥存储； 调用方传入已解析的 apiKey / 商户证书材料。
 */
public final class WechatPayV2Support {

    private static final String STATE_USER_PAYING = "USERPAYING";

    private static final String STATE_PROCESSING = "PROCESSING";

    private static final String ERROR_SYSTEM = "SYSTEMERROR";

    private static final String ERROR_ORDER_NOT_EXIST = "ORDERNOTEXIST";

    private static final String ERROR_ORDER_CLOSED = "ORDERCLOSED";

    private static final String ERROR_ORDER_PAID = "ORDERPAID";

    private static final String ERROR_REFUND_NOT_EXIST = "REFUNDNOTEXIST";

    public static final String UNIFIED_ORDER_URL = "https://api.mch.weixin.qq.com/pay/unifiedorder";

    public static final String MICROPAY_URL = "https://api.mch.weixin.qq.com/pay/micropay";

    public static final String ORDER_QUERY_URL = "https://api.mch.weixin.qq.com/pay/orderquery";

    public static final String CLOSE_ORDER_URL = "https://api.mch.weixin.qq.com/pay/closeorder";

    public static final String REVERSE_URL = "https://api.mch.weixin.qq.com/secapi/pay/reverse";

    public static final String REFUND_QUERY_URL = "https://api.mch.weixin.qq.com/pay/refundquery";

    public static final String REFUND_URL = "https://api.mch.weixin.qq.com/secapi/pay/refund";

    public static final String DOWNLOAD_BILL_URL = "https://api.mch.weixin.qq.com/pay/downloadbill";

    public static final String DOWNLOAD_FUND_FLOW_URL =
            "https://api.mch.weixin.qq.com/pay/downloadfundflow";

    private final String micropayUrl;

    private final String orderQueryUrl;

    private final String closeOrderUrl;

    private final String reverseUrl;

    private final String refundQueryUrl;

    private final String refundUrl;

    private final String downloadBillUrl;

    private final String downloadFundFlowUrl;

    public WechatPayV2Support() {
        this(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
                UNIFIED_ORDER_URL,
                MICROPAY_URL,
                ORDER_QUERY_URL,
                CLOSE_ORDER_URL,
                REVERSE_URL,
                REFUND_QUERY_URL,
                REFUND_URL,
                DOWNLOAD_BILL_URL,
                DOWNLOAD_FUND_FLOW_URL);
    }

    WechatPayV2Support(HttpClient httpClient, String unifiedOrderUrl) {
        this(
                httpClient,
                unifiedOrderUrl,
                MICROPAY_URL,
                ORDER_QUERY_URL,
                CLOSE_ORDER_URL,
                REVERSE_URL,
                REFUND_QUERY_URL,
                REFUND_URL);
    }

    WechatPayV2Support(HttpClient httpClient, String unifiedOrderUrl, String refundUrl) {
        this(
                httpClient,
                unifiedOrderUrl,
                MICROPAY_URL,
                ORDER_QUERY_URL,
                CLOSE_ORDER_URL,
                REVERSE_URL,
                REFUND_QUERY_URL,
                refundUrl);
    }

    WechatPayV2Support(
            HttpClient httpClient, String unifiedOrderUrl, String micropayUrl, String refundUrl) {
        this(
                httpClient,
                unifiedOrderUrl,
                micropayUrl,
                ORDER_QUERY_URL,
                CLOSE_ORDER_URL,
                REVERSE_URL,
                REFUND_QUERY_URL,
                refundUrl);
    }

    WechatPayV2Support(
            HttpClient httpClient,
            String unifiedOrderUrl,
            String micropayUrl,
            String orderQueryUrl,
            String refundUrl) {
        this(
                httpClient,
                unifiedOrderUrl,
                micropayUrl,
                orderQueryUrl,
                CLOSE_ORDER_URL,
                REVERSE_URL,
                REFUND_QUERY_URL,
                refundUrl);
    }

    WechatPayV2Support(
            HttpClient httpClient,
            String unifiedOrderUrl,
            String micropayUrl,
            String orderQueryUrl,
            String closeOrderUrl,
            String refundUrl) {
        this(
                httpClient,
                unifiedOrderUrl,
                micropayUrl,
                orderQueryUrl,
                closeOrderUrl,
                REVERSE_URL,
                REFUND_QUERY_URL,
                refundUrl);
    }

    WechatPayV2Support(
            HttpClient httpClient,
            String unifiedOrderUrl,
            String micropayUrl,
            String orderQueryUrl,
            String closeOrderUrl,
            String reverseUrl,
            String refundUrl) {
        this(
                httpClient,
                unifiedOrderUrl,
                micropayUrl,
                orderQueryUrl,
                closeOrderUrl,
                reverseUrl,
                REFUND_QUERY_URL,
                refundUrl);
    }

    WechatPayV2Support(
            HttpClient httpClient,
            String unifiedOrderUrl,
            String micropayUrl,
            String orderQueryUrl,
            String closeOrderUrl,
            String reverseUrl,
            String refundQueryUrl,
            String refundUrl) {
        this(
                httpClient,
                unifiedOrderUrl,
                micropayUrl,
                orderQueryUrl,
                closeOrderUrl,
                reverseUrl,
                refundQueryUrl,
                refundUrl,
                DOWNLOAD_BILL_URL);
    }

    WechatPayV2Support(
            HttpClient httpClient,
            String unifiedOrderUrl,
            String micropayUrl,
            String orderQueryUrl,
            String closeOrderUrl,
            String reverseUrl,
            String refundQueryUrl,
            String refundUrl,
            String downloadBillUrl) {
        this(
                httpClient,
                unifiedOrderUrl,
                micropayUrl,
                orderQueryUrl,
                closeOrderUrl,
                reverseUrl,
                refundQueryUrl,
                refundUrl,
                downloadBillUrl,
                DOWNLOAD_FUND_FLOW_URL);
    }

    WechatPayV2Support(
            HttpClient httpClient,
            String unifiedOrderUrl,
            String micropayUrl,
            String orderQueryUrl,
            String closeOrderUrl,
            String reverseUrl,
            String refundQueryUrl,
            String refundUrl,
            String downloadBillUrl,
            String downloadFundFlowUrl) {
        this.micropayUrl = micropayUrl;
        this.orderQueryUrl = orderQueryUrl;
        this.closeOrderUrl = closeOrderUrl;
        this.reverseUrl = reverseUrl;
        this.refundQueryUrl = refundQueryUrl;
        this.refundUrl = refundUrl;
        this.downloadBillUrl = downloadBillUrl;
        this.downloadFundFlowUrl = downloadFundFlowUrl;
        this.protocol = new WechatPayV2Protocol(httpClient);
        this.prepay = new WechatPrepayService(unifiedOrderUrl, protocol);
    }

    public record JsapiClientParams(
            String appId,
            String timeStamp,
            String nonceStr,
            String packageValue,
            String signType,
            String paySign,
            String prepayId) {}

    public record NativeClientParams(String codeUrl) {}

    /** H5（MWEB）跳转 URL（ADR-0097）。 */
    public record MwebClientParams(String mwebUrl) {}

    /** 原生 APP 调起参数（ADR-0097）。 */
    public record AppClientParams(
            String appId,
            String partnerId,
            String prepayId,
            String packageValue,
            String nonceStr,
            String timeStamp,
            String sign) {}

    /** {@code paid=false} 且 {@code pendingCode} 非空表示用户支付中，账本保持 ACCEPTED。 */
    public record MicropayResult(boolean paid, String channelTradeId, String pendingCode) {}

    /**
     * 查单结果（ADR-0094）。{@code paid=true} 时 {@code channelTradeId} 必填； {@code pending=true}
     * 表示用户支付中；否则未支付/关闭等（账本不改）。
     */
    public record OrderQueryResult(
            boolean paid, boolean pending, String channelTradeId, String tradeState) {}

    /**
     * 退款查单结果（ADR-0098）。{@code refunded=true} 时 {@code channelRefundId} 必填； {@code pending=true}
     * 表示处理中。
     */
    public record RefundQueryResult(
            boolean refunded, boolean pending, String channelRefundId, String refundState) {}

    /** 对账单下载结果（ADR-0099）。微信恒为 {@code delivery=CONTENT}。 */
    public record BillDownloadResult(String delivery, String content, String billType) {}

    /**
     * @param amountMinor 来自 {@code total_fee}（分）；@param currency 来自 {@code fee_type}，缺省 CNY
     */
    public record NotifyPayload(
            String orderId, String channelTradeId, long amountMinor, String currency) {}

    public JsapiClientParams jsapiPrepay(
            String appId,
            String mchId,
            String apiKey,
            String notifyUrl,
            String openId,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String clientIp) {
        return prepay.jsapiPrepay(
                appId, mchId, apiKey, notifyUrl, openId, outTradeNo, body, totalFeeFen, clientIp);
    }

    /** 微信 NATIVE（主扫）：返回 {@code code_url}（ADR-0092）。 */
    public NativeClientParams nativePrepay(
            String appId,
            String mchId,
            String apiKey,
            String notifyUrl,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String clientIp) {
        return prepay.nativePrepay(
                appId, mchId, apiKey, notifyUrl, outTradeNo, body, totalFeeFen, clientIp);
    }

    /** 微信 H5（MWEB）：返回 {@code mweb_url}（ADR-0097）。 */
    public MwebClientParams mwebPrepay(
            String appId,
            String mchId,
            String apiKey,
            String notifyUrl,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String clientIp) {
        return prepay.mwebPrepay(
                appId, mchId, apiKey, notifyUrl, outTradeNo, body, totalFeeFen, clientIp);
    }

    /** 微信 APP 调起参数（ADR-0097）。 */
    public AppClientParams appPrepay(
            String appId,
            String mchId,
            String apiKey,
            String notifyUrl,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String clientIp) {
        return prepay.appPrepay(
                appId, mchId, apiKey, notifyUrl, outTradeNo, body, totalFeeFen, clientIp);
    }

    /** 微信付款码被扫（ADR-0093）。 */
    public MicropayResult micropay(
            String appId,
            String mchId,
            String apiKey,
            String outTradeNo,
            String body,
            int totalFeeFen,
            String authCode,
            String clientIp) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        WechatPayV2Protocol.require(authCode, "authCode");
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
        order.put("auth_code", authCode.trim());
        order.put("sign", signMd5(order, apiKey));
        Map<String, String> response = protocol.postXml(micropayUrl, toXml(order));
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("return_code", "")))
            throw new IllegalStateException(
                    "微信付款码失败: " + response.getOrDefault("return_msg", "return_code"));
        if (RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("result_code", ""))) {
            String tradeId = response.get("transaction_id");
            if (tradeId == null || tradeId.isBlank())
                throw new IllegalStateException("微信付款码成功但未返回 transaction_id");
            return new MicropayResult(true, tradeId.trim(), null);
        }
        String errCode = response.getOrDefault("err_code", "");
        if (STATE_USER_PAYING.equalsIgnoreCase(errCode) || ERROR_SYSTEM.equalsIgnoreCase(errCode))
            return new MicropayResult(false, null, errCode);
        throw new IllegalStateException(
                "微信付款码支付失败: "
                        + response.getOrDefault(
                                "err_code_des", errCode.isBlank() ? "result_code" : errCode));
    }

    /** 微信查单（ADR-0094）。 */
    public OrderQueryResult orderQuery(
            String appId, String mchId, String apiKey, String outTradeNo) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> query = new TreeMap<>();
        query.put("appid", appId.trim());
        query.put("mch_id", mchId.trim());
        query.put("nonce_str", nonce);
        query.put("out_trade_no", outTradeNo.trim());
        query.put("sign", signMd5(query, apiKey));
        Map<String, String> response = protocol.postXml(orderQueryUrl, toXml(query));
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("return_code", "")))
            throw new IllegalStateException(
                    "微信查单失败: " + response.getOrDefault("return_msg", "return_code"));
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("result_code", ""))) {
            String errCode = response.getOrDefault("err_code", "");
            if (ERROR_ORDER_NOT_EXIST.equalsIgnoreCase(errCode))
                return new OrderQueryResult(false, false, null, "ORDERNOTEXIST");
            throw new IllegalStateException(
                    "微信查单失败: "
                            + response.getOrDefault(
                                    "err_code_des", errCode.isBlank() ? "result_code" : errCode));
        }
        String tradeState = response.getOrDefault("trade_state", "");
        if (RESPONSE_SUCCESS.equalsIgnoreCase(tradeState)) {
            String tradeId = response.get("transaction_id");
            if (tradeId == null || tradeId.isBlank())
                throw new IllegalStateException("微信查单成功但未返回 transaction_id");
            return new OrderQueryResult(true, false, tradeId.trim(), "SUCCESS");
        }
        if (STATE_USER_PAYING.equalsIgnoreCase(tradeState))
            return new OrderQueryResult(false, true, null, "USERPAYING");
        return new OrderQueryResult(
                false,
                false,
                null,
                tradeState.isBlank() ? "UNKNOWN" : tradeState.trim().toUpperCase(Locale.ROOT));
    }

    /** 微信关单（ADR-0095）。成功或订单已关闭/不存在视为可关； 已支付（{@code ORDERPAID}）抛错，调用方应先查单。 */
    public void closeOrder(String appId, String mchId, String apiKey, String outTradeNo) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> params = new TreeMap<>();
        params.put("appid", appId.trim());
        params.put("mch_id", mchId.trim());
        params.put("nonce_str", nonce);
        params.put("out_trade_no", outTradeNo.trim());
        params.put("sign", signMd5(params, apiKey));
        Map<String, String> response = protocol.postXml(closeOrderUrl, toXml(params));
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("return_code", "")))
            throw new IllegalStateException(
                    "微信关单失败: " + response.getOrDefault("return_msg", "return_code"));
        if (RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("result_code", ""))) return;
        String errCode = response.getOrDefault("err_code", "");
        if (ERROR_ORDER_CLOSED.equalsIgnoreCase(errCode)
                || ERROR_ORDER_NOT_EXIST.equalsIgnoreCase(errCode)) return;
        if (ERROR_ORDER_PAID.equalsIgnoreCase(errCode))
            throw new IllegalStateException("微信订单已支付，请先 sync-channel");
        throw new IllegalStateException(
                "微信关单失败: "
                        + response.getOrDefault(
                                "err_code_des", errCode.isBlank() ? "result_code" : errCode));
    }

    /** 微信付款码撤销（ADR-0096，secapi mTLS）。成功或不存在视为可撤； 已支付抛错。 */
    public void reverse(
            String appId,
            String mchId,
            String apiKey,
            String merchantCertMaterialJson,
            String outTradeNo) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(merchantCertMaterialJson, "merchantCert");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> params = new TreeMap<>();
        params.put("appid", appId.trim());
        params.put("mch_id", mchId.trim());
        params.put("nonce_str", nonce);
        params.put("out_trade_no", outTradeNo.trim());
        params.put("sign", signMd5(params, apiKey));
        reverseWithClient(httpClientWithMerchantCert(merchantCertMaterialJson), params);
    }

    /** 测试注入用：跳过证书构建，直接用给定客户端 POST 撤销。 */
    void reverseWithClient(HttpClient client, TreeMap<String, String> signedParams) {
        Map<String, String> response = protocol.postXml(client, reverseUrl, toXml(signedParams));
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("return_code", "")))
            throw new IllegalStateException(
                    "微信撤销失败: " + response.getOrDefault("return_msg", "return_code"));
        if (RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("result_code", ""))) return;
        String errCode = response.getOrDefault("err_code", "");
        if (ERROR_ORDER_NOT_EXIST.equalsIgnoreCase(errCode)) return;
        if (ERROR_ORDER_PAID.equalsIgnoreCase(errCode))
            throw new IllegalStateException("微信订单已支付，请先 sync-channel");
        throw new IllegalStateException(
                "微信撤销失败: "
                        + response.getOrDefault(
                                "err_code_des", errCode.isBlank() ? "result_code" : errCode));
    }

    /**
     * 微信对账单下载（ADR-0099）。成功返回 CSV 正文；失败响应为 XML，fail-closed。
     *
     * @param billDateYmd {@code yyyyMMdd}
     * @param billType {@code ALL}/{@code SUCCESS}/{@code REFUND}/{@code RECHARGE_REFUND}；空则 {@code
     *     ALL}
     */
    public BillDownloadResult downloadBill(
            String appId, String mchId, String apiKey, String billDateYmd, String billType) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(billDateYmd, "billDate");
        String type = WechatPayV2Protocol.blankTo(billType, "ALL").trim().toUpperCase(Locale.ROOT);
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> query = new TreeMap<>();
        query.put("appid", appId.trim());
        query.put("mch_id", mchId.trim());
        query.put("nonce_str", nonce);
        query.put("bill_date", billDateYmd.trim());
        query.put("bill_type", type);
        query.put("sign", signMd5(query, apiKey));
        return parseBillCsvBody(
                protocol.postXmlRaw(downloadBillUrl, toXml(query)), type, "微信对账单下载失败");
    }

    /**
     * 微信资金账单下载（ADR-0100）。成功返回 CSV 正文；失败响应为 XML，fail-closed。
     *
     * @param billDateYmd {@code yyyyMMdd}
     * @param accountType {@code Basic}/{@code Operation}/{@code Fees}；空则 {@code Basic}
     */
    public BillDownloadResult downloadFundFlow(
            String appId, String mchId, String apiKey, String billDateYmd, String accountType) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(billDateYmd, "billDate");
        String type = WechatPayV2Protocol.blankTo(accountType, "Basic").trim();
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> query = new TreeMap<>();
        query.put("appid", appId.trim());
        query.put("mch_id", mchId.trim());
        query.put("nonce_str", nonce);
        query.put("bill_date", billDateYmd.trim());
        query.put("account_type", type);
        query.put("sign", signMd5(query, apiKey));
        return parseBillCsvBody(
                protocol.postXmlRaw(downloadFundFlowUrl, toXml(query)), type, "微信资金账单下载失败");
    }

    private static BillDownloadResult parseBillCsvBody(
            String body, String type, String failPrefix) {
        if (body == null || body.isBlank())
            throw new IllegalStateException(failPrefix + ": empty body");
        String trimmed = body.trim();
        if (trimmed.startsWith("<")) {
            Map<String, String> response = parseXml(trimmed);
            String detail =
                    WechatPayV2Protocol.blankTo(
                            response.get("return_msg"),
                            WechatPayV2Protocol.blankTo(
                                    response.get("err_code_des"),
                                    response.getOrDefault("return_code", "xml")));
            throw new IllegalStateException(failPrefix + ": " + detail);
        }
        return new BillDownloadResult("CONTENT", body, type);
    }

    /** 微信退款查单（ADR-0098）。 */
    public RefundQueryResult refundQuery(
            String appId, String mchId, String apiKey, String outRefundNo) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(outRefundNo, "refundId");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> query = new TreeMap<>();
        query.put("appid", appId.trim());
        query.put("mch_id", mchId.trim());
        query.put("nonce_str", nonce);
        query.put("out_refund_no", outRefundNo.trim());
        query.put("sign", signMd5(query, apiKey));
        Map<String, String> response = protocol.postXml(refundQueryUrl, toXml(query));
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("return_code", "")))
            throw new IllegalStateException(
                    "微信退款查单失败: " + response.getOrDefault("return_msg", "return_code"));
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("result_code", ""))) {
            String errCode = response.getOrDefault("err_code", "");
            if (ERROR_REFUND_NOT_EXIST.equalsIgnoreCase(errCode))
                return new RefundQueryResult(false, false, null, "REFUNDNOTEXIST");
            throw new IllegalStateException(
                    "微信退款查单失败: "
                            + response.getOrDefault(
                                    "err_code_des", errCode.isBlank() ? "result_code" : errCode));
        }
        String refundState = response.getOrDefault("refund_status_0", "");
        if (RESPONSE_SUCCESS.equalsIgnoreCase(refundState)) {
            String refundId = response.get("refund_id_0");
            if (refundId == null || refundId.isBlank()) refundId = outRefundNo.trim();
            return new RefundQueryResult(true, false, refundId.trim(), "SUCCESS");
        }
        if (STATE_PROCESSING.equalsIgnoreCase(refundState))
            return new RefundQueryResult(false, true, null, "PROCESSING");
        return new RefundQueryResult(
                false,
                false,
                null,
                refundState.isBlank() ? "UNKNOWN" : refundState.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * 申请退款（secapi，需商户证书 mTLS）。{@code merchantCertMaterialJson} 为 {@code
     * {"certPem":"...","keyPem":"..."}}。
     *
     * @return 微信 {@code refund_id}；缺省时回落 {@code outRefundNo}
     */
    public String refund(
            String appId,
            String mchId,
            String apiKey,
            String merchantCertMaterialJson,
            String outTradeNo,
            String outRefundNo,
            int totalFeeFen,
            int refundFeeFen,
            String refundDesc) {
        WechatPayV2Protocol.require(appId, "channelAppId");
        WechatPayV2Protocol.require(mchId, "merchantNo");
        WechatPayV2Protocol.require(apiKey, "apiKey");
        WechatPayV2Protocol.require(merchantCertMaterialJson, "merchantCert");
        WechatPayV2Protocol.require(outTradeNo, "orderId");
        WechatPayV2Protocol.require(outRefundNo, "refundId");
        if (totalFeeFen < 1 || refundFeeFen < 1)
            throw new IllegalArgumentException("amountMinor must be >= 1");
        if (refundFeeFen > totalFeeFen)
            throw new IllegalArgumentException("refund amount exceeds order amount");
        String nonce = UUID.randomUUID().toString().replace("-", "");
        TreeMap<String, String> params = new TreeMap<>();
        params.put("appid", appId.trim());
        params.put("mch_id", mchId.trim());
        params.put("nonce_str", nonce);
        params.put("out_trade_no", outTradeNo.trim());
        params.put("out_refund_no", outRefundNo.trim());
        params.put("total_fee", String.valueOf(totalFeeFen));
        params.put("refund_fee", String.valueOf(refundFeeFen));
        params.put("refund_desc", WechatPayV2Protocol.blankTo(refundDesc, "订单退款"));
        params.put("sign", signMd5(params, apiKey));
        return refundWithClient(
                httpClientWithMerchantCert(merchantCertMaterialJson), params, outRefundNo.trim());
    }

    /** 测试注入用：跳过证书构建，直接用给定客户端 POST 退款。 */
    String refundWithClient(
            HttpClient client, TreeMap<String, String> signedParams, String outRefundNo) {
        Map<String, String> response = protocol.postXml(client, refundUrl, toXml(signedParams));
        WechatPayV2Protocol.requireWechatSuccess(response, "微信退款失败");
        String refundId = response.get("refund_id");
        return refundId == null || refundId.isBlank() ? outRefundNo : refundId.trim();
    }

    public NotifyPayload verifyAndParseNotify(String apiKey, String rawXml) {
        WechatPayV2Protocol.require(apiKey, "apiKey");
        if (rawXml == null || rawXml.isBlank())
            throw new IllegalArgumentException("rawBody is required");
        Map<String, String> params = parseXml(rawXml);
        String sign = params.get("sign");
        if (sign == null || sign.isBlank())
            throw new IllegalArgumentException("notify missing sign");
        TreeMap<String, String> forSign = new TreeMap<>(params);
        forSign.remove("sign");
        String expected = signMd5(forSign, apiKey);
        if (!expected.equalsIgnoreCase(sign.trim()))
            throw new IllegalArgumentException("WeChat notify signature mismatch");
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(params.getOrDefault("return_code", ""))
                || !RESPONSE_SUCCESS.equalsIgnoreCase(params.getOrDefault("result_code", "")))
            throw new IllegalArgumentException("WeChat notify not success");
        String orderId = params.get("out_trade_no");
        String tradeId = params.get("transaction_id");
        if (orderId == null || orderId.isBlank() || tradeId == null || tradeId.isBlank())
            throw new IllegalArgumentException("WeChat notify missing out_trade_no/transaction_id");
        String totalFee = params.get("total_fee");
        if (totalFee == null || totalFee.isBlank())
            throw new IllegalArgumentException("WeChat notify missing total_fee");
        long amountMinor;
        try {
            amountMinor = Long.parseLong(totalFee.trim());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("WeChat notify total_fee invalid", exception);
        }
        if (amountMinor < 1)
            throw new IllegalArgumentException("WeChat notify total_fee must be >= 1");
        String currency = params.get("fee_type");
        if (currency == null || currency.isBlank()) currency = "CNY";
        return new NotifyPayload(
                orderId.trim(),
                tradeId.trim(),
                amountMinor,
                currency.trim().toUpperCase(Locale.ROOT));
    }

    static String signMd5(TreeMap<String, String> params, String apiKey) {
        return WechatPayV2Protocol.signMd5(params, apiKey);
    }

    static String toXml(Map<String, String> params) {
        return WechatPayV2Protocol.toXml(params);
    }

    static Map<String, String> parseXml(String xml) {
        return WechatPayV2Protocol.parseXml(xml);
    }

    static HttpClient httpClientWithMerchantCert(String materialJson) {
        return WechatPayV2Protocol.httpClientWithMerchantCert(materialJson);
    }

    private final WechatPayV2Protocol protocol;

    private final WechatPrepayService prepay;
}
