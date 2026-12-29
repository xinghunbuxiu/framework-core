package io.framework.payment.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class WechatPayV2SupportTest {

    @Test
    void signsMd5Deterministically() {
        TreeMap<String, String> params = new TreeMap<>();
        params.put("appid", "wx123");
        params.put("mch_id", "1900000109");
        params.put("nonce_str", "abc");
        String sign = WechatPayV2Support.signMd5(params, "192006250b4c09247ec02edce69f6a2d");
        assertThat(sign)
                .isEqualTo(WechatPayV2Support.signMd5(params, "192006250b4c09247ec02edce69f6a2d"));
        assertThat(sign).hasSize(32).isUpperCase();
    }

    @Test
    void verifiesNotifyAndExtractsTradeIds() {
        TreeMap<String, String> params = new TreeMap<>();
        params.put("return_code", "SUCCESS");
        params.put("result_code", "SUCCESS");
        params.put("out_trade_no", "ord_1");
        params.put("transaction_id", "wx_trade_9");
        params.put("total_fee", "199");
        params.put("fee_type", "CNY");
        String sign = WechatPayV2Support.signMd5(params, "test_key");
        String xml =
                WechatPayV2Support.toXml(
                        new TreeMap<>(params) {
                            {
                                put("sign", sign);
                            }
                        });
        WechatPayV2Support.NotifyPayload payload =
                new WechatPayV2Support().verifyAndParseNotify("test_key", xml);
        assertThat(payload.orderId()).isEqualTo("ord_1");
        assertThat(payload.channelTradeId()).isEqualTo("wx_trade_9");
        assertThat(payload.amountMinor()).isEqualTo(199L);
        assertThat(payload.currency()).isEqualTo("CNY");
    }

    @Test
    void rejectsNotifyMissingTotalFee() {
        TreeMap<String, String> params = new TreeMap<>();
        params.put("return_code", "SUCCESS");
        params.put("result_code", "SUCCESS");
        params.put("out_trade_no", "ord_1");
        params.put("transaction_id", "wx_trade_9");
        String sign = WechatPayV2Support.signMd5(params, "test_key");
        String xml =
                WechatPayV2Support.toXml(
                        new TreeMap<>(params) {
                            {
                                put("sign", sign);
                            }
                        });
        assertThatThrownBy(() -> new WechatPayV2Support().verifyAndParseNotify("test_key", xml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("total_fee");
    }

    @Test
    void rejectsBadNotifySignature() {
        String xml =
                "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                        + "<result_code><![CDATA[SUCCESS]]></result_code>"
                        + "<out_trade_no><![CDATA[ord_1]]></out_trade_no>"
                        + "<transaction_id><![CDATA[t1]]></transaction_id>"
                        + "<sign><![CDATA[DEADBEEF]]></sign></xml>";
        assertThatThrownBy(() -> new WechatPayV2Support().verifyAndParseNotify("k", xml))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signature");
    }

    @Test
    @SuppressWarnings("unchecked")
    void jsapiPrepayBuildsClientParamsFromUnifiedOrder() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<prepay_id><![CDATA[wx201410272009395522657a690389285100]]></prepay_id></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(http, "https://example.test/unifiedorder");
        WechatPayV2Support.JsapiClientParams params =
                support.jsapiPrepay(
                        "wxAPP",
                        "1900000109",
                        "api_key",
                        "https://pay.example/notify",
                        "openid_1",
                        "ord_42",
                        "午餐",
                        199,
                        "127.0.0.1");
        assertThat(params.prepayId()).startsWith("wx2014");
        assertThat(params.packageValue()).isEqualTo("prepay_id=" + params.prepayId());
        assertThat(params.signType()).isEqualTo("MD5");
        assertThat(params.paySign()).hasSize(32);
    }

    @Test
    @SuppressWarnings("unchecked")
    void mwebPrepayReturnsMwebUrl() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<mweb_url><![CDATA[https://wx.tenpay.com/cgi-bin/mmpayweb-bin/checkmweb?prepay_id=wx]]></mweb_url></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(http, "https://example.test/unifiedorder");
        WechatPayV2Support.MwebClientParams params =
                support.mwebPrepay(
                        "wxAPP",
                        "1900000109",
                        "api_key",
                        "https://pay.example/notify",
                        "ord_42",
                        "午餐",
                        199,
                        "127.0.0.1");
        assertThat(params.mwebUrl()).contains("mmpayweb-bin");
    }

    @Test
    @SuppressWarnings("unchecked")
    void appPrepayReturnsAppClientParams() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<prepay_id><![CDATA[wx201410272009395522657a690389285100]]></prepay_id></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(http, "https://example.test/unifiedorder");
        WechatPayV2Support.AppClientParams params =
                support.appPrepay(
                        "wxAPP",
                        "1900000109",
                        "api_key",
                        "https://pay.example/notify",
                        "ord_42",
                        "午餐",
                        199,
                        "127.0.0.1");
        assertThat(params.prepayId()).startsWith("wx2014");
        assertThat(params.packageValue()).isEqualTo("Sign=WXPay");
        assertThat(params.partnerId()).isEqualTo("1900000109");
        assertThat(params.sign()).hasSize(32);
    }

    @Test
    @SuppressWarnings("unchecked")
    void nativePrepayReturnsCodeUrl() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<code_url><![CDATA[weixin://wxpay/bizpayurl?pr=xxxx]]></code_url></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(http, "https://example.test/unifiedorder");
        WechatPayV2Support.NativeClientParams params =
                support.nativePrepay(
                        "wxAPP",
                        "1900000109",
                        "api_key",
                        "https://pay.example/notify",
                        "ord_42",
                        "午餐",
                        199,
                        "127.0.0.1");
        assertThat(params.codeUrl()).startsWith("weixin://");
    }

    @Test
    @SuppressWarnings("unchecked")
    void downloadBillReturnsCsvContent() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("交易时间,公众账号ID\n2026-12-18,wxAPP");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/reverse",
                        "https://example.test/refundquery",
                        "https://example.test/refund",
                        "https://example.test/downloadbill");
        WechatPayV2Support.BillDownloadResult result =
                support.downloadBill("wxAPP", "1900000109", "api_key", "20261218", null);
        assertThat(result.delivery()).isEqualTo("CONTENT");
        assertThat(result.billType()).isEqualTo("ALL");
        assertThat(result.content()).startsWith("交易时间");
    }

    @Test
    @SuppressWarnings("unchecked")
    void downloadBillRejectsXmlErrorBody() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[FAIL]]></return_code>"
                                + "<return_msg><![CDATA[No Bill Exist]]></return_msg></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/reverse",
                        "https://example.test/refundquery",
                        "https://example.test/refund",
                        "https://example.test/downloadbill");
        assertThatThrownBy(
                        () ->
                                support.downloadBill(
                                        "wxAPP", "1900000109", "api_key", "20261218", "ALL"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No Bill Exist");
    }

    @Test
    @SuppressWarnings("unchecked")
    void downloadFundFlowReturnsCsvContent() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("记账时间,微信支付业务单号\n2026-12-18,1000");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/reverse",
                        "https://example.test/refundquery",
                        "https://example.test/refund",
                        "https://example.test/downloadbill",
                        "https://example.test/downloadfundflow");
        WechatPayV2Support.BillDownloadResult result =
                support.downloadFundFlow("wxAPP", "1900000109", "api_key", "20261218", null);
        assertThat(result.delivery()).isEqualTo("CONTENT");
        assertThat(result.billType()).isEqualTo("Basic");
        assertThat(result.content()).startsWith("记账时间");
    }

    @Test
    @SuppressWarnings("unchecked")
    void refundQueryReturnsRefundedOnSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<refund_status_0><![CDATA[SUCCESS]]></refund_status_0>"
                                + "<refund_id_0><![CDATA[5000000034201901231234567890]]></refund_id_0></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/reverse",
                        "https://example.test/refundquery",
                        "https://example.test/refund");
        WechatPayV2Support.RefundQueryResult result =
                support.refundQuery("wxAPP", "1900000109", "api_key", "rfd_1");
        assertThat(result.refunded()).isTrue();
        assertThat(result.pending()).isFalse();
        assertThat(result.channelRefundId()).isEqualTo("5000000034201901231234567890");
        assertThat(result.refundState()).isEqualTo("SUCCESS");
    }

    @Test
    @SuppressWarnings("unchecked")
    void refundQueryReturnsPendingOnProcessing() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<refund_status_0><![CDATA[PROCESSING]]></refund_status_0></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/reverse",
                        "https://example.test/refundquery",
                        "https://example.test/refund");
        WechatPayV2Support.RefundQueryResult result =
                support.refundQuery("wxAPP", "1900000109", "api_key", "rfd_1");
        assertThat(result.refunded()).isFalse();
        assertThat(result.pending()).isTrue();
        assertThat(result.refundState()).isEqualTo("PROCESSING");
    }

    @Test
    @SuppressWarnings("unchecked")
    void reverseSucceedsOnResultSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/reverse",
                        "https://example.test/refund");
        TreeMap<String, String> params = new TreeMap<>();
        params.put("appid", "wxAPP");
        params.put("mch_id", "1900000109");
        params.put("nonce_str", "n");
        params.put("out_trade_no", "ord_42");
        params.put("sign", WechatPayV2Support.signMd5(params, "api_key"));
        support.reverseWithClient(http, params);
    }

    @Test
    @SuppressWarnings("unchecked")
    void reverseRejectsAlreadyPaid() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[FAIL]]></result_code>"
                                + "<err_code><![CDATA[ORDERPAID]]></err_code></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/reverse",
                        "https://example.test/refund");
        TreeMap<String, String> params = new TreeMap<>();
        params.put("appid", "wxAPP");
        params.put("mch_id", "1900000109");
        params.put("nonce_str", "n");
        params.put("out_trade_no", "ord_42");
        params.put("sign", WechatPayV2Support.signMd5(params, "api_key"));
        assertThatThrownBy(() -> support.reverseWithClient(http, params))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("已支付");
    }

    @Test
    @SuppressWarnings("unchecked")
    void closeOrderSucceedsOnResultSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/refund");
        support.closeOrder("wxAPP", "1900000109", "api_key", "ord_42");
    }

    @Test
    @SuppressWarnings("unchecked")
    void closeOrderTreatsAlreadyClosedAsSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[FAIL]]></result_code>"
                                + "<err_code><![CDATA[ORDERCLOSED]]></err_code></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/refund");
        support.closeOrder("wxAPP", "1900000109", "api_key", "ord_42");
    }

    @Test
    @SuppressWarnings("unchecked")
    void closeOrderRejectsAlreadyPaid() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[FAIL]]></result_code>"
                                + "<err_code><![CDATA[ORDERPAID]]></err_code></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/closeorder",
                        "https://example.test/refund");
        assertThatThrownBy(() -> support.closeOrder("wxAPP", "1900000109", "api_key", "ord_42"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("已支付");
    }

    @Test
    @SuppressWarnings("unchecked")
    void orderQueryReturnsPaidOnSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<trade_state><![CDATA[SUCCESS]]></trade_state>"
                                + "<transaction_id><![CDATA[wx_query_1]]></transaction_id></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/refund");
        WechatPayV2Support.OrderQueryResult result =
                support.orderQuery("wxAPP", "1900000109", "api_key", "ord_42");
        assertThat(result.paid()).isTrue();
        assertThat(result.pending()).isFalse();
        assertThat(result.channelTradeId()).isEqualTo("wx_query_1");
        assertThat(result.tradeState()).isEqualTo("SUCCESS");
    }

    @Test
    @SuppressWarnings("unchecked")
    void orderQueryReturnsPendingOnUserPaying() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<trade_state><![CDATA[USERPAYING]]></trade_state></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/orderquery",
                        "https://example.test/refund");
        WechatPayV2Support.OrderQueryResult result =
                support.orderQuery("wxAPP", "1900000109", "api_key", "ord_42");
        assertThat(result.paid()).isFalse();
        assertThat(result.pending()).isTrue();
        assertThat(result.tradeState()).isEqualTo("USERPAYING");
    }

    @Test
    @SuppressWarnings("unchecked")
    void micropayReturnsPaidOnSuccess() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<transaction_id><![CDATA[wx_micro_1]]></transaction_id></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/refund");
        WechatPayV2Support.MicropayResult result =
                support.micropay(
                        "wxAPP",
                        "1900000109",
                        "api_key",
                        "ord_42",
                        "午餐",
                        199,
                        "134567890123456789",
                        "127.0.0.1");
        assertThat(result.paid()).isTrue();
        assertThat(result.pendingCode()).isNull();
        assertThat(result.channelTradeId()).isEqualTo("wx_micro_1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void micropayReturnsPendingOnUserPaying() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[FAIL]]></result_code>"
                                + "<err_code><![CDATA[USERPAYING]]></err_code>"
                                + "<err_code_des><![CDATA[需要用户输入支付密码]]></err_code_des></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http,
                        "https://example.test/unifiedorder",
                        "https://example.test/micropay",
                        "https://example.test/refund");
        WechatPayV2Support.MicropayResult result =
                support.micropay(
                        "wxAPP",
                        "1900000109",
                        "api_key",
                        "ord_42",
                        "午餐",
                        199,
                        "134567890123456789",
                        "127.0.0.1");
        assertThat(result.paid()).isFalse();
        assertThat(result.pendingCode()).isEqualTo("USERPAYING");
        assertThat(result.channelTradeId()).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void refundWithClientReturnsRefundId() throws Exception {
        HttpClient http = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body())
                .thenReturn(
                        "<xml><return_code><![CDATA[SUCCESS]]></return_code>"
                                + "<result_code><![CDATA[SUCCESS]]></result_code>"
                                + "<refund_id><![CDATA[5000000034201901231234567890]]></refund_id></xml>");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(response);

        WechatPayV2Support support =
                new WechatPayV2Support(
                        http, "https://example.test/unifiedorder", "https://example.test/refund");
        TreeMap<String, String> params = new TreeMap<>();
        params.put("appid", "wxAPP");
        params.put("mch_id", "1900000109");
        params.put("nonce_str", "n");
        params.put("out_trade_no", "ord_42");
        params.put("out_refund_no", "rfd_1");
        params.put("total_fee", "199");
        params.put("refund_fee", "50");
        params.put("sign", WechatPayV2Support.signMd5(params, "api_key"));
        String refundId = support.refundWithClient(http, params, "rfd_1");
        assertThat(refundId).isEqualTo("5000000034201901231234567890");
    }
}
