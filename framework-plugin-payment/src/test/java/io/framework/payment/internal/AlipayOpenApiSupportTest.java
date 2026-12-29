package io.framework.payment.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class AlipayOpenApiSupportTest {

    private final KeyPair pair = newPair();

    @Test
    void formatsYuanFromMinorUnits() {
        assertThat(AlipayOpenApiSupport.formatYuan(1)).isEqualTo("0.01");
        assertThat(AlipayOpenApiSupport.formatYuan(199)).isEqualTo("1.99");
        assertThat(AlipayOpenApiSupport.formatYuan(100)).isEqualTo("1.00");
    }

    @Test
    void verifiesNotifyAndExtractsTradeIds() throws Exception {
        Map<String, String> params = paidNotify();
        String body = signedBody(params, pair);
        AlipayOpenApiSupport.NotifyPayload payload =
                new AlipayOpenApiSupport().verifyAndParseNotify(publicPem(pair), body);
        assertThat(payload.orderId()).isEqualTo("ord_ali_1");
        assertThat(payload.channelTradeId()).isEqualTo("2026121922001");
        assertThat(payload.amountMinor()).isEqualTo(199L);
        assertThat(payload.currency()).isEqualTo("CNY");
    }

    @Test
    void parsesYuanToMinor() {
        assertThat(AlipayOpenApiSupport.parseYuanToMinor("1.99")).isEqualTo(199L);
        assertThat(AlipayOpenApiSupport.parseYuanToMinor("0.01")).isEqualTo(1L);
        assertThatThrownBy(() -> AlipayOpenApiSupport.parseYuanToMinor("1.999"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsBadNotifySignatureAndUnpaidStatus() throws Exception {
        String body = signedBody(paidNotify(), pair);
        assertThatThrownBy(
                        () ->
                                new AlipayOpenApiSupport()
                                        .verifyAndParseNotify(publicPem(newPair()), body))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signature");

        Map<String, String> waiting = paidNotify();
        waiting.put("trade_status", "WAIT_BUYER_PAY");
        String unpaid = signedBody(waiting, pair);
        assertThatThrownBy(
                        () ->
                                new AlipayOpenApiSupport()
                                        .verifyAndParseNotify(publicPem(pair), unpaid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not paid");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeCreateReturnsTradeNoFromGateway() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_create_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"trade_no\":\"202612191122334455\",\"out_trade_no\":\"ord_42\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.MiniappClientParams params =
                support.tradeCreate(
                        "2021000000000001",
                        privatePem(pair),
                        "https://pay.example/notify",
                        "buyer_2088",
                        "ord_42",
                        "午餐",
                        199);
        assertThat(params.tradeNo()).isEqualTo("202612191122334455");
    }

    @Test
    void tradeWapPayReturnsPayUrl() throws Exception {
        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(mock(HttpClient.class), "https://example.test/gateway.do");
        AlipayOpenApiSupport.WapClientParams params =
                support.tradeWapPay(
                        "2021000000000001",
                        privatePem(pair),
                        "https://pay.example/notify",
                        "ord_42",
                        "门店收银",
                        199);
        assertThat(params.payUrl()).startsWith("https://example.test/gateway.do?");
        assertThat(params.payUrl()).contains("method=alipay.trade.wap.pay");
        assertThat(params.payUrl()).contains("sign=");
    }

    @Test
    void tradeAppPayReturnsOrderString() throws Exception {
        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(mock(HttpClient.class), "https://example.test/gateway.do");
        AlipayOpenApiSupport.AppPayClientParams params =
                support.tradeAppPay(
                        "2021000000000001",
                        privatePem(pair),
                        "https://pay.example/notify",
                        "ord_42",
                        "门店收银",
                        199);
        assertThat(params.orderString()).contains("method=alipay.trade.app.pay");
        assertThat(params.orderString()).contains("sign=");
        assertThat(params.orderString()).doesNotContain("https://");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradePrecreateReturnsQrCode() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_precreate_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"out_trade_no\":\"ord_42\",\"qr_code\":\"https://qr.alipay.com/bax08666\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.QrClientParams params =
                support.tradePrecreate(
                        "2021000000000001",
                        privatePem(pair),
                        "https://pay.example/notify",
                        "ord_42",
                        "门店收银",
                        199);
        assertThat(params.qrCode()).startsWith("https://qr.alipay.com/");
    }

    @Test
    @SuppressWarnings("unchecked")
    void billDownloadUrlQueryReturnsUrl() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_data_dataservice_bill_downloadurl_query_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"bill_download_url\":\"https://dwbillcenter.alipay.com/billDownload.do?token=abc\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.BillDownloadResult result =
                support.billDownloadUrlQuery(
                        "2021000000000001", privatePem(pair), "2026-12-18", null);
        assertThat(result.delivery()).isEqualTo("URL");
        assertThat(result.billType()).isEqualTo("trade");
        assertThat(result.downloadUrl()).contains("billDownload.do");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeRefundQueryReturnsRefundedOnSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_fastpay_refund_query_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"trade_no\":\"202612191122334455\",\"out_trade_no\":\"ord_42\","
                                + "\"out_request_no\":\"rfd_1\",\"refund_status\":\"REFUND_SUCCESS\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.RefundQueryResult result =
                support.tradeRefundQuery("2021000000000001", privatePem(pair), "ord_42", "rfd_1");
        assertThat(result.refunded()).isTrue();
        assertThat(result.pending()).isFalse();
        assertThat(result.channelRefundId()).isEqualTo("202612191122334455");
        assertThat(result.refundStatus()).isEqualTo("REFUND_SUCCESS");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeRefundQueryReturnsPendingWhenStatusMissing() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_fastpay_refund_query_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"out_trade_no\":\"ord_42\",\"out_request_no\":\"rfd_1\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.RefundQueryResult result =
                support.tradeRefundQuery("2021000000000001", privatePem(pair), "ord_42", "rfd_1");
        assertThat(result.refunded()).isFalse();
        assertThat(result.pending()).isTrue();
        assertThat(result.refundStatus()).isEqualTo("PROCESSING");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeCancelSucceedsOnCode10000() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_cancel_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"out_trade_no\":\"ord_42\",\"action\":\"close\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        support.tradeCancel("2021000000000001", privatePem(pair), "ord_42");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeCancelRejectsAlreadyPaid() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_cancel_response\":{\"code\":\"40004\",\"msg\":\"Business Failed\","
                                + "\"sub_code\":\"ACQ.TRADE_HAS_SUCCESS\",\"sub_msg\":\"交易已支付\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        assertThatThrownBy(
                        () -> support.tradeCancel("2021000000000001", privatePem(pair), "ord_42"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("已支付");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeCloseSucceedsOnCode10000() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_close_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"out_trade_no\":\"ord_42\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        support.tradeClose("2021000000000001", privatePem(pair), "ord_42");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeCloseTreatsNotExistAsSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_close_response\":{\"code\":\"40004\",\"msg\":\"Business Failed\","
                                + "\"sub_code\":\"ACQ.TRADE_NOT_EXIST\",\"sub_msg\":\"交易不存在\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        support.tradeClose("2021000000000001", privatePem(pair), "ord_42");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeCloseRejectsAlreadyPaid() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_close_response\":{\"code\":\"40004\",\"msg\":\"Business Failed\","
                                + "\"sub_code\":\"ACQ.TRADE_HAS_SUCCESS\",\"sub_msg\":\"交易已支付\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        assertThatThrownBy(() -> support.tradeClose("2021000000000001", privatePem(pair), "ord_42"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("已支付");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeQueryReturnsPaidOnSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_query_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"trade_no\":\"202612191122334455\",\"out_trade_no\":\"ord_42\","
                                + "\"trade_status\":\"TRADE_SUCCESS\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.TradeQueryResult result =
                support.tradeQuery("2021000000000001", privatePem(pair), "ord_42");
        assertThat(result.paid()).isTrue();
        assertThat(result.pending()).isFalse();
        assertThat(result.channelTradeId()).isEqualTo("202612191122334455");
        assertThat(result.tradeStatus()).isEqualTo("TRADE_SUCCESS");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeQueryReturnsPendingOnWaitBuyerPay() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_query_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"out_trade_no\":\"ord_42\",\"trade_status\":\"WAIT_BUYER_PAY\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.TradeQueryResult result =
                support.tradeQuery("2021000000000001", privatePem(pair), "ord_42");
        assertThat(result.paid()).isFalse();
        assertThat(result.pending()).isTrue();
        assertThat(result.tradeStatus()).isEqualTo("WAIT_BUYER_PAY");
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradePayReturnsPaidOnSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_pay_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"trade_no\":\"202612191122334455\",\"out_trade_no\":\"ord_42\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.BarcodePayResult result =
                support.tradePay(
                        "2021000000000001",
                        privatePem(pair),
                        "https://pay.example/notify",
                        "ord_42",
                        "门店收银",
                        199,
                        "286661234567890123");
        assertThat(result.paid()).isTrue();
        assertThat(result.channelTradeId()).isEqualTo("202612191122334455");
        assertThat(result.pendingCode()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradePayReturnsPendingOnWaitingBuyer() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_pay_response\":{\"code\":\"10003\",\"msg\":\"order success pay inprocess\","
                                + "\"sub_code\":\"ACQ.PAYMENT_AUTH_CODE_INVALID\",\"out_trade_no\":\"ord_42\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        AlipayOpenApiSupport.BarcodePayResult result =
                support.tradePay(
                        "2021000000000001",
                        privatePem(pair),
                        null,
                        "ord_42",
                        "门店收银",
                        199,
                        "286661234567890123");
        assertThat(result.paid()).isFalse();
        assertThat(result.pendingCode()).isEqualTo("ACQ.PAYMENT_AUTH_CODE_INVALID");
        assertThat(result.channelTradeId()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void tradeRefundReturnsChannelRefundId() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "{\"alipay_trade_refund_response\":{\"code\":\"10000\",\"msg\":\"Success\","
                                + "\"trade_no\":\"202612191122334455\",\"out_trade_no\":\"ord_42\","
                                + "\"fund_change\":\"Y\"}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        AlipayOpenApiSupport support =
                new AlipayOpenApiSupport(http, "https://example.test/gateway.do");
        String channelRefundId =
                support.tradeRefund(
                        "2021000000000001", privatePem(pair), "ord_42", "rfd_9", 50, "部分退款");
        assertThat(channelRefundId).isEqualTo("202612191122334455");
    }

    @Test
    void signAndVerifyRoundTrip() {
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", "2021000000000001");
        params.put("biz_content", "{\"out_trade_no\":\"o1\"}");
        params.put("method", "alipay.trade.create");
        String sign = AlipayOpenApiSupport.signRsa2(params, privatePem(pair));
        String content = AlipayOpenApiSupport.signContent(params);
        assertThat(AlipayOpenApiSupport.verifyRsa2(content, sign, publicPem(pair))).isTrue();
    }

    private static Map<String, String> paidNotify() {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("app_id", "2021000000000001");
        p.put("out_trade_no", "ord_ali_1");
        p.put("trade_no", "2026121922001");
        p.put("trade_status", "TRADE_SUCCESS");
        p.put("total_amount", "1.99");
        p.put("subject", "测试订单");
        return p;
    }

    private static String signedBody(Map<String, String> params, KeyPair keyPair) throws Exception {
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(keyPair.getPrivate());
        s.update(AlipayOpenApiSupport.signContent(params).getBytes(StandardCharsets.UTF_8));
        Map<String, String> all = new LinkedHashMap<>(params);
        all.put("sign_type", "RSA2");
        all.put("sign", Base64.getEncoder().encodeToString(s.sign()));
        StringBuilder body = new StringBuilder();
        all.forEach(
                (k, v) ->
                        body.append(body.isEmpty() ? "" : "&")
                                .append(k)
                                .append('=')
                                .append(URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return body.toString();
    }

    private static String privatePem(KeyPair keyPair) {
        return "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'})
                        .encodeToString(keyPair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----";
    }

    private static String publicPem(KeyPair keyPair) {
        return "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'})
                        .encodeToString(keyPair.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----";
    }

    private static KeyPair newPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            return gen.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
