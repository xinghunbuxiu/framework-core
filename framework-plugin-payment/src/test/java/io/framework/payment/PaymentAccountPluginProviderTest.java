package io.framework.payment;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.framework.api.node.NodeHandler;
import io.framework.api.payment.PaymentAccountAccess;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaymentAccountPluginProviderTest {
    private final PaymentAccountPluginProvider provider = new PaymentAccountPluginProvider();
    private final InMemoryAccounts accounts = new InMemoryAccounts();
    private Map<String, NodeHandler> handlers;

    @BeforeEach
    void setUp() {
        PluginContext context = new PluginContext() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T service(String serviceId, Class<T> serviceContract) {
                if (PaymentAccountPluginProvider.SERVICE_ACCOUNT.equals(serviceId))
                    return (T) accounts;
                if (PaymentAccountPluginProvider.SERVICE_SECRET.equals(serviceId))
                    return (T) new SecretMaterialAccess() {
                        @Override public void assertRegistered(String secretRef) {}
                        @Override public void assertUsableByOwnerApp(String secretRef, String ownerAppCode) {}
                        @Override public boolean hasMaterial(String secretRef) { return true; }
                        @Override public String resolvePlaintext(String secretRef) { return "x"; }
                    };
                throw new IllegalArgumentException(serviceId);
            }

            @Override
            public Map<String, String> configuration() {
                return Map.of();
            }
        };
        Map<String, NodeContribution> byKey = provider.contribute(context).stream()
            .collect(Collectors.toMap(NodeContribution::contributionKey, c -> c));
        handlers = byKey.get(PaymentAccountPluginProvider.ACCOUNT_CONTRIBUTION_KEY).handlers();
    }

    @Test
    void publishesResolveBindAndReifyActions() {
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_RESOLVE));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_BIND_SCOPE));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_BIND_NODE));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_REIFY_SCOPE));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_MATERIALIZE_RELATION));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ORDER_ACCEPT));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ORDER_GET));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ORDER_PREPAY));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ORDER_CHARGE_CODE));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ORDER_SYNC_CHANNEL));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ORDER_CLOSE_CHANNEL));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ORDER_CANCEL_CHANNEL));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ORDER_NOTIFY_COMPLETE));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_CHANNEL_INGEST_NOTIFY));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_REFUND_ACCEPT));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_REFUND_GET));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_REFUND_EXECUTE));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_REFUND_SYNC_CHANNEL));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_REFUND_NOTIFY_COMPLETE));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ACCOUNT_DOWNLOAD_BILL));
        assertTrue(handlers.containsKey(PaymentAccountPluginProvider.ACTION_ACCOUNT_DOWNLOAD_FUND_FLOW));
    }

    @Test
    void acceptsOrderAndRefundWithoutChannelCall() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.store")
            .put("displayName", "Store")
            .put("channel", "WECHAT")
            .put("merchantNo", "200")
            .put("apiSecretRef", "secret:store")
            .put("ownerAppCode", "demo.app"), auth);

        var accepted = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_1")
                .put("accountId", "pay.store")
                .put("amountMinor", 199)
                .put("currency", "cny")
                .put("subject", "demo sku")
                .put("bizRef", "biz.demo.1"),
            auth);
        assertEquals(true, accepted.path("accepted").asBoolean());
        assertEquals("ord_1", accepted.path("orderId").asText());
        assertEquals("ACCEPTED", accepted.path("status").asText());

        var order = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_GET).handle(
            JsonNodeFactory.instance.objectNode().put("orderId", "ord_1"), auth);
        assertEquals(true, order.path("found").asBoolean());
        assertEquals(199, order.path("amountMinor").asLong());
        assertEquals("CNY", order.path("currency").asText());

        var prepaid = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_PREPAY).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_1")
                .put("buyerRef", "openid_demo")
                .put("clientIp", "127.0.0.1"),
            auth);
        assertEquals(true, prepaid.path("accepted").asBoolean());
        assertEquals("ACCEPTED", prepaid.path("status").asText());
        assertTrue(prepaid.path("prepayId").asText().contains("ord_1"));
        assertTrue(prepaid.path("clientParamsJson").asText().contains("paySign"));

        var completed = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_NOTIFY_COMPLETE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_1")
                .put("channelTradeId", "wx_trade_1")
                .put("expectedRevision", 1),
            auth);
        assertEquals(true, completed.path("found").asBoolean());
        assertEquals("COMPLETED", completed.path("status").asText());
        assertEquals("wx_trade_1", completed.path("channelTradeId").asText());
        assertEquals(2, completed.path("revision").asLong());

        var refund = handlers.get(PaymentAccountPluginProvider.ACTION_REFUND_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("refundId", "rfd_1")
                .put("orderId", "ord_1")
                .put("amountMinor", 50)
                .put("reason", "partial"),
            auth);
        assertEquals(true, refund.path("accepted").asBoolean());
        assertEquals("rfd_1", refund.path("refundId").asText());
        assertEquals("ACCEPTED", refund.path("status").asText());

        var refundExecuted = handlers.get(PaymentAccountPluginProvider.ACTION_REFUND_EXECUTE).handle(
            JsonNodeFactory.instance.objectNode().put("refundId", "rfd_1"), auth);
        assertEquals(true, refundExecuted.path("found").asBoolean());
        assertEquals("COMPLETED", refundExecuted.path("status").asText());
        assertEquals("ch_refund_rfd_1", refundExecuted.path("channelRefundId").asText());

        var refundGet = handlers.get(PaymentAccountPluginProvider.ACTION_REFUND_GET).handle(
            JsonNodeFactory.instance.objectNode().put("refundId", "rfd_1"), auth);
        assertEquals(true, refundGet.path("found").asBoolean());
        assertEquals(50, refundGet.path("amountMinor").asLong());
        assertEquals("COMPLETED", refundGet.path("status").asText());

        var refund2 = handlers.get(PaymentAccountPluginProvider.ACTION_REFUND_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("refundId", "rfd_2")
                .put("orderId", "ord_1")
                .put("amountMinor", 10),
            auth);
        assertEquals("ACCEPTED", refund2.path("status").asText());
        var refundNotify = handlers.get(PaymentAccountPluginProvider.ACTION_REFUND_NOTIFY_COMPLETE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("refundId", "rfd_2")
                .put("channelRefundId", "wx_refund_2")
                .put("expectedRevision", 1),
            auth);
        assertEquals("COMPLETED", refundNotify.path("status").asText());
        assertEquals("wx_refund_2", refundNotify.path("channelRefundId").asText());
    }

    @Test
    void chargeCodeCompletesAcceptedOrder() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.pos")
            .put("displayName", "POS")
            .put("channel", "WECHAT")
            .put("merchantNo", "300")
            .put("apiSecretRef", "secret:pos")
            .put("ownerAppCode", "demo.app"), auth);

        handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_pos_1")
                .put("accountId", "pay.pos")
                .put("amountMinor", 88)
                .put("currency", "CNY")
                .put("subject", "barcode"),
            auth);

        var pending = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_CHARGE_CODE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_pos_1")
                .put("authCode", "pending:USERPAYING")
                .put("clientIp", "127.0.0.1"),
            auth);
        assertEquals(true, pending.path("accepted").asBoolean());
        assertEquals(false, pending.path("paid").asBoolean());
        assertEquals(true, pending.path("pending").asBoolean());
        assertEquals("USERPAYING", pending.path("pendingCode").asText());
        assertEquals("ACCEPTED", pending.path("status").asText());
        assertEquals(1, pending.path("revision").asLong());

        var paid = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_CHARGE_CODE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_pos_1")
                .put("authCode", "134567890123456789")
                .put("clientIp", "127.0.0.1"),
            auth);
        assertEquals(true, paid.path("paid").asBoolean());
        assertEquals(false, paid.path("pending").asBoolean());
        assertEquals("COMPLETED", paid.path("status").asText());
        assertEquals("micropay_ord_pos_1", paid.path("channelTradeId").asText());
        assertEquals(2, paid.path("revision").asLong());

        var idempotent = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_CHARGE_CODE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_pos_1")
                .put("authCode", "134567890123456789"),
            auth);
        assertEquals(true, idempotent.path("paid").asBoolean());
        assertEquals("COMPLETED", idempotent.path("status").asText());
        assertEquals("micropay_ord_pos_1", idempotent.path("channelTradeId").asText());
        assertEquals(2, idempotent.path("revision").asLong());
    }

    @Test
    void syncChannelCompletesAcceptedOrderFromChannel() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.sync")
            .put("displayName", "Sync")
            .put("channel", "WECHAT")
            .put("merchantNo", "400")
            .put("apiSecretRef", "secret:sync")
            .put("ownerAppCode", "demo.app"), auth);

        handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_sync_1")
                .put("accountId", "pay.sync")
                .put("amountMinor", 50)
                .put("currency", "CNY")
                .put("subject", "sync"),
            auth);

        var unpaid = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_SYNC_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("orderId", "ord_sync_1"), auth);
        assertEquals(true, unpaid.path("accepted").asBoolean());
        assertEquals(false, unpaid.path("paid").asBoolean());
        assertEquals(true, unpaid.path("pending").asBoolean());
        assertEquals("USERPAYING", unpaid.path("tradeState").asText());
        assertEquals("ACCEPTED", unpaid.path("status").asText());

        accounts.forceChannelPaid("ord_sync_1");
        var paid = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_SYNC_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("orderId", "ord_sync_1"), auth);
        assertEquals(true, paid.path("paid").asBoolean());
        assertEquals(false, paid.path("pending").asBoolean());
        assertEquals("COMPLETED", paid.path("status").asText());
        assertEquals("query_ord_sync_1", paid.path("channelTradeId").asText());
        assertEquals("SUCCESS", paid.path("tradeState").asText());
        assertEquals(2, paid.path("revision").asLong());

        var idempotent = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_SYNC_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("orderId", "ord_sync_1"), auth);
        assertEquals(true, idempotent.path("paid").asBoolean());
        assertEquals("COMPLETED", idempotent.path("status").asText());
        assertEquals(2, idempotent.path("revision").asLong());
    }

    @Test
    void closeChannelFailsAcceptedOrder() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.close")
            .put("displayName", "Close")
            .put("channel", "WECHAT")
            .put("merchantNo", "500")
            .put("apiSecretRef", "secret:close")
            .put("ownerAppCode", "demo.app"), auth);

        handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_close_1")
                .put("accountId", "pay.close")
                .put("amountMinor", 30)
                .put("currency", "CNY")
                .put("subject", "abandon"),
            auth);

        var closed = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_CLOSE_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("orderId", "ord_close_1"), auth);
        assertEquals(true, closed.path("accepted").asBoolean());
        assertEquals(true, closed.path("closed").asBoolean());
        assertEquals("FAILED", closed.path("status").asText());
        assertEquals(2, closed.path("revision").asLong());

        var idempotent = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_CLOSE_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("orderId", "ord_close_1"), auth);
        assertEquals(true, idempotent.path("closed").asBoolean());
        assertEquals("FAILED", idempotent.path("status").asText());
        assertEquals(2, idempotent.path("revision").asLong());
    }

    @Test
    void cancelChannelFailsAcceptedOrder() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.cancel")
            .put("displayName", "Cancel")
            .put("channel", "WECHAT")
            .put("merchantNo", "600")
            .put("apiSecretRef", "secret:cancel")
            .put("ownerAppCode", "demo.app"), auth);

        handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_cancel_1")
                .put("accountId", "pay.cancel")
                .put("amountMinor", 40)
                .put("currency", "CNY")
                .put("subject", "userpaying"),
            auth);

        var cancelled = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_CANCEL_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("orderId", "ord_cancel_1"), auth);
        assertEquals(true, cancelled.path("accepted").asBoolean());
        assertEquals(true, cancelled.path("cancelled").asBoolean());
        assertEquals("FAILED", cancelled.path("status").asText());
        assertEquals(2, cancelled.path("revision").asLong());

        var idempotent = handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_CANCEL_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("orderId", "ord_cancel_1"), auth);
        assertEquals(true, idempotent.path("cancelled").asBoolean());
        assertEquals("FAILED", idempotent.path("status").asText());
        assertEquals(2, idempotent.path("revision").asLong());
    }

    @Test
    void downloadBillReturnsContentForWechatAccount() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.bill")
            .put("displayName", "Bill")
            .put("channel", "WECHAT")
            .put("merchantNo", "800")
            .put("apiSecretRef", "secret:bill")
            .put("ownerAppCode", "demo.app"), auth);

        var result = handlers.get(PaymentAccountPluginProvider.ACTION_ACCOUNT_DOWNLOAD_BILL).handle(
            JsonNodeFactory.instance.objectNode()
                .put("accountId", "pay.bill")
                .put("billDate", "2026-12-18"),
            auth);
        assertEquals(true, result.path("accepted").asBoolean());
        assertEquals("pay.bill", result.path("accountId").asText());
        assertEquals("2026-12-18", result.path("billDate").asText());
        assertEquals("ALL", result.path("billType").asText());
        assertEquals("CONTENT", result.path("delivery").asText());
        assertEquals("交易时间,公众账号ID\n2026-12-18,wxAPP", result.path("content").asText());
        assertTrue(result.path("downloadUrl").isNull() || result.path("downloadUrl").asText().isEmpty());
    }

    @Test
    void downloadFundFlowReturnsContentForWechatAccount() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.fund")
            .put("displayName", "Fund")
            .put("channel", "WECHAT")
            .put("merchantNo", "801")
            .put("apiSecretRef", "secret:fund")
            .put("ownerAppCode", "demo.app"), auth);

        var result = handlers.get(PaymentAccountPluginProvider.ACTION_ACCOUNT_DOWNLOAD_FUND_FLOW).handle(
            JsonNodeFactory.instance.objectNode()
                .put("accountId", "pay.fund")
                .put("billDate", "2026-12-18"),
            auth);
        assertEquals(true, result.path("accepted").asBoolean());
        assertEquals("pay.fund", result.path("accountId").asText());
        assertEquals("2026-12-18", result.path("billDate").asText());
        assertEquals("Basic", result.path("billType").asText());
        assertEquals("CONTENT", result.path("delivery").asText());
        assertEquals("记账时间,微信支付业务单号\n2026-12-18,1000", result.path("content").asText());
    }

    @Test
    void syncRefundChannelCompletesAcceptedRefund() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.rsync")
            .put("displayName", "RSync")
            .put("channel", "WECHAT")
            .put("merchantNo", "700")
            .put("apiSecretRef", "secret:rsync")
            .put("ownerAppCode", "demo.app"), auth);

        handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_rsync_1")
                .put("accountId", "pay.rsync")
                .put("amountMinor", 100)
                .put("currency", "CNY")
                .put("subject", "rsync"),
            auth);
        handlers.get(PaymentAccountPluginProvider.ACTION_ORDER_NOTIFY_COMPLETE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("orderId", "ord_rsync_1")
                .put("channelTradeId", "wx_rsync_1")
                .put("expectedRevision", 1),
            auth);
        handlers.get(PaymentAccountPluginProvider.ACTION_REFUND_ACCEPT).handle(
            JsonNodeFactory.instance.objectNode()
                .put("refundId", "rfd_rsync_1")
                .put("orderId", "ord_rsync_1")
                .put("amountMinor", 50),
            auth);

        var pending = handlers.get(PaymentAccountPluginProvider.ACTION_REFUND_SYNC_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("refundId", "rfd_rsync_1"), auth);
        assertEquals(true, pending.path("accepted").asBoolean());
        assertEquals(false, pending.path("refunded").asBoolean());
        assertEquals(true, pending.path("pending").asBoolean());
        assertEquals("PROCESSING", pending.path("refundState").asText());
        assertEquals("ACCEPTED", pending.path("status").asText());

        accounts.forceChannelRefunded("rfd_rsync_1");
        var refunded = handlers.get(PaymentAccountPluginProvider.ACTION_REFUND_SYNC_CHANNEL).handle(
            JsonNodeFactory.instance.objectNode().put("refundId", "rfd_rsync_1"), auth);
        assertEquals(true, refunded.path("refunded").asBoolean());
        assertEquals(false, refunded.path("pending").asBoolean());
        assertEquals("COMPLETED", refunded.path("status").asText());
        assertEquals("query_rfd_rsync_1", refunded.path("channelRefundId").asText());
        assertEquals(2, refunded.path("revision").asLong());
    }

    @Test
    void resolveUsesCallerOrderedScopeRefs() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.platform")
            .put("displayName", "Platform")
            .put("channel", "WECHAT")
            .put("merchantNo", "100")
            .put("apiSecretRef", "secret:platform")
            .put("ownerAppCode", "demo.app"), auth);
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.store")
            .put("displayName", "Store")
            .put("channel", "WECHAT")
            .put("merchantNo", "200")
            .put("apiSecretRef", "secret:store")
            .put("ownerAppCode", "demo.app"), auth);

        handlers.get(PaymentAccountPluginProvider.ACTION_BIND_SCOPE).handle(JsonNodeFactory.instance.objectNode()
            .put("scopeRef", "scope.platform")
            .put("accountId", "pay.platform"), auth);
        handlers.get(PaymentAccountPluginProvider.ACTION_BIND_SCOPE).handle(JsonNodeFactory.instance.objectNode()
            .put("scopeRef", "scope.store")
            .put("accountId", "pay.store"), auth);

        var storeFirst = handlers.get(PaymentAccountPluginProvider.ACTION_RESOLVE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("channel", "WECHAT")
                .set("scopeRefs", JsonNodeFactory.instance.arrayNode()
                    .add("scope.store").add("scope.platform")),
            auth);
        assertEquals("pay.store", storeFirst.path("account").path("accountId").asText());
        assertEquals("BOUND", storeFirst.path("reasonCode").asText());

        var platformOnly = handlers.get(PaymentAccountPluginProvider.ACTION_RESOLVE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("channel", "WECHAT")
                .set("scopeRefs", JsonNodeFactory.instance.arrayNode()
                    .add("scope.other").add("scope.platform")),
            auth);
        assertEquals("pay.platform", platformOnly.path("account").path("accountId").asText());
    }

    @Test
    void bindNodeAndReifyScopeProjectsNodeIds() {
        AuthenticatedContext auth = new AuthenticatedContext(null, null, null, Map.of());
        handlers.get(PaymentAccountPluginProvider.ACTION_CREATE).handle(JsonNodeFactory.instance.objectNode()
            .put("accountId", "pay.store")
            .put("displayName", "Store")
            .put("channel", "WECHAT")
            .put("merchantNo", "200")
            .put("apiSecretRef", "secret:store")
            .put("ownerAppCode", "demo.app"), auth);

        var bound = handlers.get(PaymentAccountPluginProvider.ACTION_BIND_NODE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("accountId", "pay.store")
                .put("frameworkNodeId", "22222222-2222-2222-2222-222222222222")
                .put("expectedRevision", 1),
            auth);
        assertEquals("22222222-2222-2222-2222-222222222222", bound.path("frameworkNodeId").asText());

        handlers.get(PaymentAccountPluginProvider.ACTION_BIND_SCOPE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("scopeRef", "11111111-1111-1111-1111-111111111111")
                .put("accountId", "pay.store"),
            auth);

        var reified = handlers.get(PaymentAccountPluginProvider.ACTION_REIFY_SCOPE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("scopeRef", "11111111-1111-1111-1111-111111111111")
                .put("accountId", "pay.store")
                .put("sourceNodeId", "11111111-1111-1111-1111-111111111111")
                .put("expectedRevision", 1),
            auth);
        assertEquals("11111111-1111-1111-1111-111111111111", reified.path("sourceNodeId").asText());
        assertEquals("22222222-2222-2222-2222-222222222222", reified.path("targetNodeId").asText());
        // ADR-0104: reify auto-materializes
        assertEquals("33333333-3333-3333-3333-333333333333", reified.path("relationId").asText());
        assertEquals(3, reified.path("revision").asLong());

        var unbound = handlers.get(PaymentAccountPluginProvider.ACTION_UNBIND_SCOPE).handle(
            JsonNodeFactory.instance.objectNode()
                .put("scopeRef", "11111111-1111-1111-1111-111111111111")
                .put("accountId", "pay.store")
                .put("expectedRevision", 3),
            auth);
        assertEquals("DISABLED", unbound.path("status").asText());
        assertEquals("33333333-3333-3333-3333-333333333333", unbound.path("relationId").asText());
        assertTrue(accounts.revokedRelationIds.contains("33333333-3333-3333-3333-333333333333"));
    }

    private static final class InMemoryAccounts implements PaymentAccountAccess {
        private final ConcurrentHashMap<String, Account> rows = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, ScopeBinding> bindings = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Order> orders = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Refund> refunds = new ConcurrentHashMap<>();
        private final Set<String> revokedRelationIds = ConcurrentHashMap.newKeySet();
        private final Set<String> channelPaidOrderIds = ConcurrentHashMap.newKeySet();
        private final Set<String> channelRefundedIds = ConcurrentHashMap.newKeySet();

        void forceChannelPaid(String orderId) {
            channelPaidOrderIds.add(orderId);
        }

        void forceChannelRefunded(String refundId) {
            channelRefundedIds.add(refundId);
        }

        @Override
        public Account create(String accountId, String displayName, String channel, String merchantNo,
                              String channelAppId, String notifyUrl, String apiSecretRef,
                              String certificateSecretRef, String ownerAppCode) {
            OffsetDateTime now = OffsetDateTime.now();
            Account account = new Account(accountId, displayName, channel, merchantNo,
                blankToNull(channelAppId), blankToNull(notifyUrl), apiSecretRef,
                blankToNull(certificateSecretRef), ownerAppCode, null, "ACTIVE", 1L, now, now);
            rows.put(accountId, account);
            return account;
        }

        @Override
        public Account update(String accountId, String displayName, String merchantNo, String channelAppId,
                              String notifyUrl, String apiSecretRef, String certificateSecretRef,
                              long expectedRevision) {
            Account current = rows.get(accountId);
            OffsetDateTime now = OffsetDateTime.now();
            Account next = new Account(accountId, displayName, current.channel(), merchantNo,
                blankToNull(channelAppId), blankToNull(notifyUrl), apiSecretRef,
                blankToNull(certificateSecretRef), current.ownerAppCode(), current.frameworkNodeId(),
                "ACTIVE", expectedRevision + 1, current.createdAt(), now);
            rows.put(accountId, next);
            return next;
        }

        @Override
        public Account disable(String accountId, long expectedRevision) {
            Account current = rows.get(accountId);
            Account next = new Account(current.accountId(), current.displayName(), current.channel(),
                current.merchantNo(), current.channelAppId(), current.notifyUrl(), current.apiSecretRef(),
                current.certificateSecretRef(), current.ownerAppCode(), current.frameworkNodeId(),
                "DISABLED", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(accountId, next);
            return next;
        }

        @Override
        public Account bindFrameworkNode(String accountId, String frameworkNodeId, long expectedRevision) {
            Account current = rows.get(accountId);
            Account next = new Account(current.accountId(), current.displayName(), current.channel(),
                current.merchantNo(), current.channelAppId(), current.notifyUrl(), current.apiSecretRef(),
                current.certificateSecretRef(), current.ownerAppCode(), frameworkNodeId,
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(accountId, next);
            return next;
        }

        @Override
        public Account clearFrameworkNode(String accountId, long expectedRevision) {
            Account current = rows.get(accountId);
            Account next = new Account(current.accountId(), current.displayName(), current.channel(),
                current.merchantNo(), current.channelAppId(), current.notifyUrl(), current.apiSecretRef(),
                current.certificateSecretRef(), current.ownerAppCode(), null,
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            rows.put(accountId, next);
            return next;
        }

        @Override
        public List<Account> listActive(String channel) {
            return rows.values().stream()
                .filter(account -> "ACTIVE".equals(account.status()))
                .filter(account -> channel == null || channel.isBlank() || channel.equals(account.channel()))
                .toList();
        }

        @Override
        public Optional<Account> findActive(String accountId) {
            Account account = rows.get(accountId);
            if (account == null || !"ACTIVE".equals(account.status())) return Optional.empty();
            return Optional.of(account);
        }

        @Override
        public ScopeBinding bindScope(String scopeRef, String accountId, String sourceNodeId) {
            String key = scopeRef + "|" + accountId;
            Account account = rows.get(accountId);
            String target = null;
            String source = blankToNull(sourceNodeId);
            if (source != null) {
                target = account.frameworkNodeId();
            }
            ScopeBinding binding = new ScopeBinding(scopeRef, accountId, source, target, null, "ACTIVE", 1L,
                OffsetDateTime.now(), OffsetDateTime.now());
            bindings.put(key, binding);
            return source == null ? binding : materializeRelation(scopeRef, accountId, binding.revision());
        }

        @Override
        public ScopeBinding unbindScope(String scopeRef, String accountId, long expectedRevision) {
            String key = scopeRef + "|" + accountId;
            ScopeBinding current = bindings.get(key);
            if (current.relationId() != null)
                revokedRelationIds.add(current.relationId());
            ScopeBinding next = new ScopeBinding(scopeRef, accountId, current.sourceNodeId(),
                current.targetNodeId(), current.relationId(), "DISABLED", expectedRevision + 1,
                OffsetDateTime.now(), OffsetDateTime.now());
            bindings.put(key, next);
            return next;
        }

        @Override
        public ScopeBinding reifyScope(
            String scopeRef, String accountId, String sourceNodeId, long expectedRevision
        ) {
            String key = scopeRef + "|" + accountId;
            Account account = rows.get(accountId);
            ScopeBinding current = bindings.get(key);
            ScopeBinding projected = new ScopeBinding(scopeRef, accountId, sourceNodeId,
                account.frameworkNodeId(), current == null ? null : current.relationId(),
                "ACTIVE", expectedRevision + 1,
                OffsetDateTime.now(), OffsetDateTime.now());
            bindings.put(key, projected);
            return materializeRelation(scopeRef, accountId, projected.revision());
        }

        @Override
        public ScopeBinding materializeRelation(String scopeRef, String accountId, long expectedRevision) {
            String key = scopeRef + "|" + accountId;
            ScopeBinding current = bindings.get(key);
            if (current == null || !"ACTIVE".equals(current.status()))
                throw new IllegalArgumentException("binding not found or inactive");
            if (current.sourceNodeId() == null || current.targetNodeId() == null)
                throw new IllegalArgumentException("node projections required");
            ScopeBinding next = new ScopeBinding(scopeRef, accountId, current.sourceNodeId(),
                current.targetNodeId(), "33333333-3333-3333-3333-333333333333",
                "ACTIVE", expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            bindings.put(key, next);
            return next;
        }

        @Override
        public List<ScopeBinding> listActiveBindingsByScope(String scopeRef) {
            return bindings.values().stream()
                .filter(binding -> scopeRef.equals(binding.scopeRef()))
                .filter(binding -> "ACTIVE".equals(binding.status()))
                .toList();
        }

        @Override
        public Order appendAcceptedOrder(
            String orderId,
            String accountId,
            long amountMinor,
            String currency,
            String subject,
            String bizRef,
            String payloadJson
        ) {
            if (findActive(accountId).isEmpty())
                throw new IllegalArgumentException("accountId not found or inactive");
            OffsetDateTime now = OffsetDateTime.now();
            Order order = new Order(orderId, accountId, amountMinor,
                currency == null ? null : currency.trim().toUpperCase(),
                blankToNull(subject), blankToNull(bizRef),
                payloadJson == null || payloadJson.isBlank() ? "{}" : payloadJson,
                "ACCEPTED", null, 1L, now, now);
            orders.put(orderId, order);
            return order;
        }

        @Override
        public Optional<Order> findOrder(String orderId) {
            return Optional.ofNullable(orders.get(orderId));
        }

        @Override
        public List<Order> listAcceptedOrders(int limit) {
            return orders.values().stream()
                .filter(order -> "ACCEPTED".equals(order.status()))
                .limit(limit)
                .toList();
        }

        @Override
        public Order markOrderCompleted(String orderId, long expectedRevision, String channelTradeId) {
            return transitionOrder(orderId, expectedRevision, "COMPLETED", channelTradeId);
        }

        @Override
        public Order markOrderFailed(String orderId, long expectedRevision) {
            return transitionOrder(orderId, expectedRevision, "FAILED", null);
        }

        @Override
        public PrepayOutcome prepayOrder(String orderId, String buyerRef, String clientIp, String payMode) {
            Order order = orders.get(orderId);
            if (order == null || !"ACCEPTED".equals(order.status()))
                throw new IllegalStateException("order must be ACCEPTED");
            String mode = payMode == null || payMode.isBlank() ? "JSAPI" : payMode.trim().toUpperCase();
            if ("QR".equals(mode)) {
                String qr = "https://qr.example/" + orderId;
                return new PrepayOutcome(order.orderId(), qr,
                    "{\"qrCode\":\"" + qr + "\",\"tradeType\":\"PRECREATE\"}",
                    order.status(), order.revision());
            }
            if (buyerRef == null || buyerRef.isBlank())
                throw new IllegalArgumentException("buyerRef is required");
            String prepayId = "prepay_test_" + orderId;
            String params = "{\"appId\":\"wx_test\",\"timeStamp\":\"1\",\"nonceStr\":\"n\","
                + "\"package\":\"prepay_id=" + prepayId + "\",\"signType\":\"MD5\",\"paySign\":\"s\"}";
            return new PrepayOutcome(order.orderId(), prepayId, params, order.status(), order.revision());
        }

        @Override
        public ChargeCodeOutcome chargeWithAuthCode(String orderId, String authCode, String clientIp) {
            Order order = orders.get(orderId);
            if (order == null)
                throw new IllegalArgumentException("order not found");
            if ("COMPLETED".equals(order.status()))
                return new ChargeCodeOutcome(
                    order.orderId(), true, false, order.channelTradeId(), null,
                    order.status(), order.revision());
            if (!"ACCEPTED".equals(order.status()))
                throw new IllegalStateException("order must be ACCEPTED");
            if (authCode == null || authCode.isBlank())
                throw new IllegalArgumentException("authCode is required");
            if (authCode.startsWith("pending:")) {
                return new ChargeCodeOutcome(
                    order.orderId(), false, true, null, authCode.substring("pending:".length()),
                    order.status(), order.revision());
            }
            Order completed = markOrderCompleted(orderId, order.revision(), "micropay_" + orderId);
            return new ChargeCodeOutcome(
                completed.orderId(), true, false, completed.channelTradeId(), null,
                completed.status(), completed.revision());
        }

        @Override
        public SyncChannelOutcome syncFromChannel(String orderId) {
            Order order = orders.get(orderId);
            if (order == null)
                throw new IllegalArgumentException("order not found");
            if ("COMPLETED".equals(order.status()))
                return new SyncChannelOutcome(
                    order.orderId(), true, false, order.channelTradeId(), "COMPLETED",
                    order.status(), order.revision());
            if (!"ACCEPTED".equals(order.status()))
                throw new IllegalStateException("order must be ACCEPTED");
            if (channelPaidOrderIds.contains(orderId)) {
                Order completed = markOrderCompleted(orderId, order.revision(), "query_" + orderId);
                return new SyncChannelOutcome(
                    completed.orderId(), true, false, completed.channelTradeId(), "SUCCESS",
                    completed.status(), completed.revision());
            }
            return new SyncChannelOutcome(
                order.orderId(), false, true, null, "USERPAYING",
                order.status(), order.revision());
        }

        @Override
        public CloseChannelOutcome closeOnChannel(String orderId) {
            Order order = orders.get(orderId);
            if (order == null)
                throw new IllegalArgumentException("order not found");
            if ("FAILED".equals(order.status()))
                return new CloseChannelOutcome(order.orderId(), true, order.status(), order.revision());
            if ("COMPLETED".equals(order.status()))
                throw new IllegalStateException("completed order cannot be closed");
            if (!"ACCEPTED".equals(order.status()))
                throw new IllegalStateException("order must be ACCEPTED");
            Order failed = markOrderFailed(orderId, order.revision());
            return new CloseChannelOutcome(failed.orderId(), true, failed.status(), failed.revision());
        }

        @Override
        public CancelChannelOutcome cancelOnChannel(String orderId) {
            Order order = orders.get(orderId);
            if (order == null)
                throw new IllegalArgumentException("order not found");
            if ("FAILED".equals(order.status()))
                return new CancelChannelOutcome(order.orderId(), true, order.status(), order.revision());
            if ("COMPLETED".equals(order.status()))
                throw new IllegalStateException("completed order cannot be cancelled");
            if (!"ACCEPTED".equals(order.status()))
                throw new IllegalStateException("order must be ACCEPTED");
            Order failed = markOrderFailed(orderId, order.revision());
            return new CancelChannelOutcome(failed.orderId(), true, failed.status(), failed.revision());
        }

        @Override
        public Order completeFromChannelNotify(String accountId, String rawBody) {
            if (rawBody == null || !rawBody.contains("out_trade_no"))
                throw new IllegalArgumentException("invalid notify");
            // test helper: rawBody format "orderId=xxx;tradeId=yyy"
            String orderId = null;
            String tradeId = null;
            for (String part : rawBody.split(";")) {
                String[] kv = part.split("=", 2);
                if (kv.length == 2 && "orderId".equals(kv[0]))
                    orderId = kv[1];
                if (kv.length == 2 && "tradeId".equals(kv[0]))
                    tradeId = kv[1];
            }
            if (orderId == null || tradeId == null)
                throw new IllegalArgumentException("notify missing orderId/tradeId");
            Order order = orders.get(orderId);
            if (order == null || !accountId.equals(order.accountId()))
                throw new IllegalStateException("notify account mismatch");
            return markOrderCompleted(orderId, order.revision(), tradeId);
        }

        @Override
        public Refund executeChannelRefund(String refundId) {
            Refund refund = refunds.get(refundId);
            if (refund == null || !"ACCEPTED".equals(refund.status()))
                throw new IllegalStateException("refund must be ACCEPTED");
            Order order = orders.get(refund.orderId());
            if (order == null || !"COMPLETED".equals(order.status()))
                throw new IllegalStateException("order must be COMPLETED");
            return markRefundCompleted(refundId, refund.revision(), "ch_refund_" + refundId);
        }

        @Override
        public SyncRefundOutcome syncRefundFromChannel(String refundId) {
            Refund refund = refunds.get(refundId);
            if (refund == null)
                throw new IllegalArgumentException("refund not found");
            if ("COMPLETED".equals(refund.status()))
                return new SyncRefundOutcome(
                    refund.refundId(), true, false, refund.channelRefundId(), "COMPLETED",
                    refund.status(), refund.revision());
            if (!"ACCEPTED".equals(refund.status()))
                throw new IllegalStateException("refund must be ACCEPTED");
            if (channelRefundedIds.contains(refundId)) {
                Refund completed = markRefundCompleted(refundId, refund.revision(), "query_" + refundId);
                return new SyncRefundOutcome(
                    completed.refundId(), true, false, completed.channelRefundId(), "SUCCESS",
                    completed.status(), completed.revision());
            }
            return new SyncRefundOutcome(
                refund.refundId(), false, true, null, "PROCESSING",
                refund.status(), refund.revision());
        }

        @Override
        public DownloadBillOutcome downloadBill(String accountId, String billDate, String billType) {
            Account account = findActive(accountId)
                .orElseThrow(() -> new IllegalStateException("account inactive"));
            String type = billType == null || billType.isBlank() ? "ALL" : billType.trim();
            return new DownloadBillOutcome(
                account.accountId(),
                billDate.trim(),
                type,
                "CONTENT",
                "交易时间,公众账号ID\n2026-12-18,wxAPP",
                null);
        }

        @Override
        public DownloadBillOutcome downloadFundFlow(String accountId, String billDate, String billType) {
            Account account = findActive(accountId)
                .orElseThrow(() -> new IllegalStateException("account inactive"));
            String type = billType == null || billType.isBlank() ? "Basic" : billType.trim();
            return new DownloadBillOutcome(
                account.accountId(),
                billDate.trim(),
                type,
                "CONTENT",
                "记账时间,微信支付业务单号\n2026-12-18,1000",
                null);
        }

        @Override
        public Refund appendAcceptedRefund(
            String refundId,
            String orderId,
            long amountMinor,
            String reason,
            String payloadJson
        ) {
            if (findOrder(orderId).isEmpty())
                throw new IllegalArgumentException("orderId not found");
            OffsetDateTime now = OffsetDateTime.now();
            Refund refund = new Refund(refundId, orderId, amountMinor, blankToNull(reason),
                payloadJson == null || payloadJson.isBlank() ? "{}" : payloadJson,
                "ACCEPTED", null, 1L, now, now);
            refunds.put(refundId, refund);
            return refund;
        }

        @Override
        public Optional<Refund> findRefund(String refundId) {
            return Optional.ofNullable(refunds.get(refundId));
        }

        @Override
        public List<Refund> listAcceptedRefunds(int limit) {
            return refunds.values().stream()
                .filter(refund -> "ACCEPTED".equals(refund.status()))
                .limit(limit)
                .toList();
        }

        @Override
        public Refund markRefundCompleted(String refundId, long expectedRevision, String channelRefundId) {
            return transitionRefund(refundId, expectedRevision, "COMPLETED", channelRefundId);
        }

        @Override
        public Refund markRefundFailed(String refundId, long expectedRevision) {
            return transitionRefund(refundId, expectedRevision, "FAILED", null);
        }

        private Order transitionOrder(
            String orderId, long expectedRevision, String toStatus, String channelTradeId
        ) {
            Order current = orders.get(orderId);
            if (current == null || current.revision() != expectedRevision
                || !"ACCEPTED".equals(current.status()))
                throw new IllegalStateException("Order revision conflict");
            Order next = new Order(current.orderId(), current.accountId(), current.amountMinor(),
                current.currency(), current.subject(), current.bizRef(), current.payloadJson(),
                toStatus, channelTradeId, expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            orders.put(orderId, next);
            return next;
        }

        private Refund transitionRefund(
            String refundId, long expectedRevision, String toStatus, String channelRefundId
        ) {
            Refund current = refunds.get(refundId);
            if (current == null || current.revision() != expectedRevision
                || !"ACCEPTED".equals(current.status()))
                throw new IllegalStateException("Refund revision conflict");
            Refund next = new Refund(current.refundId(), current.orderId(), current.amountMinor(),
                current.reason(), current.payloadJson(), toStatus, channelRefundId,
                expectedRevision + 1, current.createdAt(), OffsetDateTime.now());
            refunds.put(refundId, next);
            return next;
        }

        private static String blankToNull(String value) {
            return value == null || value.isBlank() ? null : value;
        }
    }
}
