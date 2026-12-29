package io.framework.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.AppScope;
import io.framework.api.payment.PaymentAccountAccess;
import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.secret.SecretMaterialAccess;
import io.framework.api.security.AuthenticatedContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 支付收款账户：材料 CRUD + opaque scope USES + Node 投影 / 关系物化 + 下单/退款受理 +
 * 回调完成（ADR-0038/0051/0057/0064/0065/0086/0165）。
 */
public final class PaymentAccountPluginProvider implements FrameworkPluginProvider {
    @Override
    public java.util.Collection<Class<?>> runtimeConfiguration() {
        return java.util.List.of(
                io.framework.payment.internal.PaymentPluginRuntimeConfiguration.class);
    }

    public static final String PLUGIN_ID = "io.framework.payment";

    public static final String ACCOUNT_CONTRIBUTION_KEY = "account";
    public static final String ACCOUNT_NODE_TYPE = "APP.io.framework.payment/ACCOUNT";

    public static final String ACTION_LIST = "payment.account.list";
    public static final String ACTION_GET = "payment.account.get";
    public static final String ACTION_CREATE = "payment.account.create";
    public static final String ACTION_UPDATE = "payment.account.update";
    public static final String ACTION_DISABLE = "payment.account.disable";
    public static final String ACTION_RESOLVE = "payment.account.resolve";
    public static final String ACTION_BIND_SCOPE = "payment.account.bind-scope";
    public static final String ACTION_UNBIND_SCOPE = "payment.account.unbind-scope";
    public static final String ACTION_LIST_BINDINGS = "payment.account.list-bindings";
    public static final String ACTION_BIND_NODE = "payment.account.bind-node";
    public static final String ACTION_CLEAR_NODE = "payment.account.clear-node";
    public static final String ACTION_REIFY_SCOPE = "payment.account.reify-scope";
    public static final String ACTION_MATERIALIZE_RELATION = "payment.account.materialize-relation";
    public static final String ACTION_ORDER_ACCEPT = "payment.order.accept";
    public static final String ACTION_ORDER_GET = "payment.order.get";
    public static final String ACTION_ORDER_PREPAY = "payment.order.prepay";
    public static final String ACTION_ORDER_CHARGE_CODE = "payment.order.charge-code";
    public static final String ACTION_ORDER_SYNC_CHANNEL = "payment.order.sync-channel";
    public static final String ACTION_ORDER_CLOSE_CHANNEL = "payment.order.close-channel";
    public static final String ACTION_ORDER_CANCEL_CHANNEL = "payment.order.cancel-channel";
    public static final String ACTION_ORDER_NOTIFY_COMPLETE = "payment.order.notify-complete";
    public static final String ACTION_CHANNEL_INGEST_NOTIFY = "payment.channel.ingest-notify";
    public static final String ACTION_REFUND_ACCEPT = "payment.refund.accept";
    public static final String ACTION_REFUND_GET = "payment.refund.get";
    public static final String ACTION_REFUND_EXECUTE = "payment.refund.execute";
    public static final String ACTION_REFUND_SYNC_CHANNEL = "payment.refund.sync-channel";
    public static final String ACTION_REFUND_NOTIFY_COMPLETE = "payment.refund.notify-complete";
    public static final String ACTION_ACCOUNT_DOWNLOAD_BILL = "payment.account.download-bill";
    public static final String ACTION_ACCOUNT_DOWNLOAD_FUND_FLOW =
            "payment.account.download-fund-flow";

    public static final String SERVICE_ACCOUNT = "framework.payment.account";
    public static final String SERVICE_SECRET = "framework.secret.material";

    private final ObjectMapper mapper = new ObjectMapper();
    private PluginContext pluginContext;

    @Override
    public String pluginId() {
        return PLUGIN_ID;
    }

    @Override
    public Collection<NodeContribution> contribute(PluginContext context) {
        this.pluginContext = Objects.requireNonNull(context, "context");
        return List.of(
                new NodeContribution(
                        ACCOUNT_CONTRIBUTION_KEY,
                        Map.ofEntries(
                                Map.entry(ACTION_LIST, this::listAccounts),
                                Map.entry(ACTION_GET, this::getAccount),
                                Map.entry(ACTION_CREATE, this::createAccount),
                                Map.entry(ACTION_UPDATE, this::updateAccount),
                                Map.entry(ACTION_DISABLE, this::disableAccount),
                                Map.entry(ACTION_RESOLVE, this::resolveAccount),
                                Map.entry(ACTION_BIND_SCOPE, this::bindScope),
                                Map.entry(ACTION_UNBIND_SCOPE, this::unbindScope),
                                Map.entry(ACTION_LIST_BINDINGS, this::listBindings),
                                Map.entry(ACTION_BIND_NODE, this::bindNode),
                                Map.entry(ACTION_CLEAR_NODE, this::clearNode),
                                Map.entry(ACTION_REIFY_SCOPE, this::reifyScope),
                                Map.entry(ACTION_MATERIALIZE_RELATION, this::materializeRelation),
                                Map.entry(ACTION_ORDER_ACCEPT, this::acceptOrder),
                                Map.entry(ACTION_ORDER_GET, this::getOrder),
                                Map.entry(ACTION_ORDER_PREPAY, this::prepayOrder),
                                Map.entry(ACTION_ORDER_CHARGE_CODE, this::chargeCode),
                                Map.entry(ACTION_ORDER_SYNC_CHANNEL, this::syncChannel),
                                Map.entry(ACTION_ORDER_CLOSE_CHANNEL, this::closeChannel),
                                Map.entry(ACTION_ORDER_CANCEL_CHANNEL, this::cancelChannel),
                                Map.entry(ACTION_ORDER_NOTIFY_COMPLETE, this::notifyCompleteOrder),
                                Map.entry(ACTION_CHANNEL_INGEST_NOTIFY, this::ingestChannelNotify),
                                Map.entry(ACTION_REFUND_ACCEPT, this::acceptRefund),
                                Map.entry(ACTION_REFUND_GET, this::getRefund),
                                Map.entry(ACTION_REFUND_EXECUTE, this::executeRefund),
                                Map.entry(ACTION_REFUND_SYNC_CHANNEL, this::syncRefundChannel),
                                Map.entry(
                                        ACTION_REFUND_NOTIFY_COMPLETE, this::notifyCompleteRefund),
                                Map.entry(ACTION_ACCOUNT_DOWNLOAD_BILL, this::downloadBill),
                                Map.entry(
                                        ACTION_ACCOUNT_DOWNLOAD_FUND_FLOW,
                                        this::downloadFundFlow))));
    }

    private JsonNode listAccounts(JsonNode input, AuthenticatedContext context) {
        AccountListRequest request = read(input, AccountListRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        List<AccountView> items =
                accounts().listActive(request.channel(), owner).stream()
                        .map(AccountView::from)
                        .toList();
        return mapper.valueToTree(new AccountListResponse(items));
    }

    private JsonNode getAccount(JsonNode input, AuthenticatedContext context) {
        AccountGetRequest request = read(input, AccountGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return accounts()
                .findActive(request.accountId(), owner)
                .<JsonNode>map(account -> mapper.valueToTree(AccountGetResponse.found(account)))
                .orElseGet(() -> mapper.valueToTree(AccountGetResponse.missing()));
    }

    private JsonNode createAccount(JsonNode input, AuthenticatedContext context) {
        AccountCreateRequest request = read(input, AccountCreateRequest.class);
        String owner = AppScope.resolveOwnerAppCode(request.ownerAppCode());
        PaymentAccountRules.requireChannel(request.channel());
        SecretMaterialAccess secrets = secrets();
        secrets.assertUsableByOwnerApp(request.apiSecretRef(), owner);
        if (request.certificateSecretRef() != null && !request.certificateSecretRef().isBlank())
            secrets.assertUsableByOwnerApp(request.certificateSecretRef(), owner);
        return mapper.valueToTree(
                AccountView.from(
                        accounts()
                                .create(
                                        request.accountId(),
                                        request.displayName(),
                                        request.channel(),
                                        request.merchantNo(),
                                        request.channelAppId(),
                                        request.notifyUrl(),
                                        request.apiSecretRef(),
                                        request.certificateSecretRef(),
                                        owner)));
    }

    private JsonNode updateAccount(JsonNode input, AuthenticatedContext context) {
        AccountUpdateRequest request = read(input, AccountUpdateRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.Account current =
                accounts()
                        .findActive(request.accountId(), owner)
                        .orElseThrow(() -> new IllegalArgumentException("Account not found"));
        SecretMaterialAccess secrets = secrets();
        secrets.assertUsableByOwnerApp(request.apiSecretRef(), current.ownerAppCode());
        if (request.certificateSecretRef() != null && !request.certificateSecretRef().isBlank())
            secrets.assertUsableByOwnerApp(request.certificateSecretRef(), current.ownerAppCode());
        return mapper.valueToTree(
                AccountView.from(
                        accounts()
                                .update(
                                        request.accountId(),
                                        request.displayName(),
                                        request.merchantNo(),
                                        request.channelAppId(),
                                        request.notifyUrl(),
                                        request.apiSecretRef(),
                                        request.certificateSecretRef(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode disableAccount(JsonNode input, AuthenticatedContext context) {
        AccountDisableRequest request = read(input, AccountDisableRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                AccountView.from(
                        accounts()
                                .disable(request.accountId(), request.expectedRevision(), owner)));
    }

    private JsonNode bindNode(JsonNode input, AuthenticatedContext context) {
        BindNodeRequest request = read(input, BindNodeRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                AccountView.from(
                        accounts()
                                .bindFrameworkNode(
                                        request.accountId(),
                                        request.frameworkNodeId(),
                                        request.expectedRevision(),
                                        owner)));
    }

    private JsonNode clearNode(JsonNode input, AuthenticatedContext context) {
        ClearNodeRequest request = read(input, ClearNodeRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                AccountView.from(
                        accounts()
                                .clearFrameworkNode(
                                        request.accountId(), request.expectedRevision(), owner)));
    }

    private JsonNode resolveAccount(JsonNode input, AuthenticatedContext context) {
        AccountResolveRequest request = read(input, AccountResolveRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        String channel = PaymentAccountRules.requireChannel(request.channel());
        List<PaymentAccountAccess.Account> channelAccounts = accounts().listActive(channel, owner);
        List<String> preferred = new ArrayList<>();
        if (request.scopeRefs() != null) {
            for (String scopeRef : request.scopeRefs()) {
                if (scopeRef == null || scopeRef.isBlank()) continue;
                accounts().listActiveBindingsByScope(scopeRef.trim()).stream()
                        .filter(binding -> owner.equals(binding.ownerAppCode()))
                        .map(PaymentAccountAccess.ScopeBinding::accountId)
                        .forEach(preferred::add);
            }
        }
        PaymentAccountRules.ResolveOutcome result =
                PaymentAccountRules.resolve(channelAccounts, preferred, request.channelAppId());
        return mapper.valueToTree(AccountResolveResponse.from(result));
    }

    private JsonNode bindScope(JsonNode input, AuthenticatedContext context) {
        BindScopeRequest request = read(input, BindScopeRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                BindingView.from(
                        accounts()
                                .bindScope(
                                        request.scopeRef(),
                                        request.accountId(),
                                        owner,
                                        request.sourceNodeId())));
    }

    private JsonNode unbindScope(JsonNode input, AuthenticatedContext context) {
        UnbindScopeRequest request = read(input, UnbindScopeRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                BindingView.from(
                        accounts()
                                .unbindScope(
                                        request.scopeRef(),
                                        request.accountId(),
                                        owner,
                                        request.expectedRevision())));
    }

    private JsonNode reifyScope(JsonNode input, AuthenticatedContext context) {
        ReifyScopeRequest request = read(input, ReifyScopeRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                BindingView.from(
                        accounts()
                                .reifyScope(
                                        request.scopeRef(),
                                        request.accountId(),
                                        owner,
                                        request.sourceNodeId(),
                                        request.expectedRevision())));
    }

    private JsonNode materializeRelation(JsonNode input, AuthenticatedContext context) {
        MaterializeRelationRequest request = read(input, MaterializeRelationRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return mapper.valueToTree(
                BindingView.from(
                        accounts()
                                .materializeRelation(
                                        request.scopeRef(),
                                        request.accountId(),
                                        owner,
                                        request.expectedRevision())));
    }

    private JsonNode listBindings(JsonNode input, AuthenticatedContext context) {
        ListBindingsRequest request = read(input, ListBindingsRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        List<BindingView> items =
                accounts().listActiveBindingsByScope(request.scopeRef()).stream()
                        .filter(binding -> owner.equals(binding.ownerAppCode()))
                        .map(BindingView::from)
                        .toList();
        return mapper.valueToTree(new BindingListResponse(items));
    }

    private JsonNode acceptOrder(JsonNode input, AuthenticatedContext context) {
        OrderAcceptRequest request = read(input, OrderAcceptRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        if (accounts().findActive(request.accountId(), owner).isEmpty())
            throw new IllegalArgumentException("accountId not found or inactive");
        String orderId =
                request.orderId() == null || request.orderId().isBlank()
                        ? "ord_" + UUID.randomUUID()
                        : request.orderId();
        String payloadJson =
                request.payload() == null || request.payload().isNull()
                        ? "{}"
                        : request.payload().toString();
        PaymentAccountAccess.Order stored =
                accounts()
                        .appendAcceptedOrder(
                                orderId,
                                request.accountId(),
                                owner,
                                request.amountMinor(),
                                request.currency(),
                                request.subject(),
                                request.bizRef(),
                                payloadJson);
        return mapper.valueToTree(
                new OrderAcceptResponse(
                        true, stored.orderId(), stored.accountId(), stored.status()));
    }

    private JsonNode getOrder(JsonNode input, AuthenticatedContext context) {
        OrderGetRequest request = read(input, OrderGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return accounts()
                .findOrder(request.orderId(), owner)
                .<JsonNode>map(order -> mapper.valueToTree(OrderGetResponse.found(order)))
                .orElseGet(() -> mapper.valueToTree(OrderGetResponse.missing()));
    }

    private JsonNode prepayOrder(JsonNode input, AuthenticatedContext context) {
        OrderPrepayRequest request = read(input, OrderPrepayRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.PrepayOutcome outcome =
                accounts()
                        .prepayOrder(
                                request.orderId(),
                                owner,
                                request.buyerRef(),
                                request.clientIp(),
                                request.payMode());
        return mapper.valueToTree(
                new OrderPrepayResponse(
                        true,
                        outcome.orderId(),
                        outcome.prepayId(),
                        outcome.clientParamsJson(),
                        outcome.status(),
                        outcome.revision()));
    }

    private JsonNode chargeCode(JsonNode input, AuthenticatedContext context) {
        OrderChargeCodeRequest request = read(input, OrderChargeCodeRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.ChargeCodeOutcome outcome =
                accounts()
                        .chargeWithAuthCode(
                                request.orderId(), owner, request.authCode(), request.clientIp());
        return mapper.valueToTree(
                new OrderChargeCodeResponse(
                        true,
                        outcome.orderId(),
                        outcome.paid(),
                        outcome.pending(),
                        outcome.channelTradeId(),
                        outcome.pendingCode(),
                        outcome.status(),
                        outcome.revision()));
    }

    private JsonNode syncChannel(JsonNode input, AuthenticatedContext context) {
        OrderSyncChannelRequest request = read(input, OrderSyncChannelRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.SyncChannelOutcome outcome =
                accounts().syncFromChannel(request.orderId(), owner);
        return mapper.valueToTree(
                new OrderSyncChannelResponse(
                        true,
                        outcome.orderId(),
                        outcome.paid(),
                        outcome.pending(),
                        outcome.channelTradeId(),
                        outcome.tradeState(),
                        outcome.status(),
                        outcome.revision()));
    }

    private JsonNode closeChannel(JsonNode input, AuthenticatedContext context) {
        OrderCloseChannelRequest request = read(input, OrderCloseChannelRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.CloseChannelOutcome outcome =
                accounts().closeOnChannel(request.orderId(), owner);
        return mapper.valueToTree(
                new OrderCloseChannelResponse(
                        true,
                        outcome.orderId(),
                        outcome.closed(),
                        outcome.status(),
                        outcome.revision()));
    }

    private JsonNode cancelChannel(JsonNode input, AuthenticatedContext context) {
        OrderCancelChannelRequest request = read(input, OrderCancelChannelRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.CancelChannelOutcome outcome =
                accounts().cancelOnChannel(request.orderId(), owner);
        return mapper.valueToTree(
                new OrderCancelChannelResponse(
                        true,
                        outcome.orderId(),
                        outcome.cancelled(),
                        outcome.status(),
                        outcome.revision()));
    }

    private JsonNode notifyCompleteOrder(JsonNode input, AuthenticatedContext context) {
        OrderNotifyCompleteRequest request = read(input, OrderNotifyCompleteRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.Order completed =
                accounts()
                        .markOrderCompleted(
                                request.orderId(),
                                owner,
                                request.expectedRevision(),
                                request.channelTradeId());
        return mapper.valueToTree(OrderGetResponse.found(completed));
    }

    private JsonNode ingestChannelNotify(JsonNode input, AuthenticatedContext context) {
        ChannelIngestNotifyRequest request = read(input, ChannelIngestNotifyRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.Order completed =
                accounts().completeFromChannelNotify(request.accountId(), owner, request.rawBody());
        return mapper.valueToTree(OrderGetResponse.found(completed));
    }

    private JsonNode acceptRefund(JsonNode input, AuthenticatedContext context) {
        RefundAcceptRequest request = read(input, RefundAcceptRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        if (accounts().findOrder(request.orderId(), owner).isEmpty())
            throw new IllegalArgumentException("orderId not found");
        String refundId =
                request.refundId() == null || request.refundId().isBlank()
                        ? "rfd_" + UUID.randomUUID()
                        : request.refundId();
        String payloadJson =
                request.payload() == null || request.payload().isNull()
                        ? "{}"
                        : request.payload().toString();
        PaymentAccountAccess.Refund stored =
                accounts()
                        .appendAcceptedRefund(
                                refundId,
                                request.orderId(),
                                owner,
                                request.amountMinor(),
                                request.reason(),
                                payloadJson);
        return mapper.valueToTree(
                new RefundAcceptResponse(
                        true, stored.refundId(), stored.orderId(), stored.status()));
    }

    private JsonNode getRefund(JsonNode input, AuthenticatedContext context) {
        RefundGetRequest request = read(input, RefundGetRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        return accounts()
                .findRefund(request.refundId(), owner)
                .<JsonNode>map(refund -> mapper.valueToTree(RefundGetResponse.found(refund)))
                .orElseGet(() -> mapper.valueToTree(RefundGetResponse.missing()));
    }

    private JsonNode executeRefund(JsonNode input, AuthenticatedContext context) {
        RefundExecuteRequest request = read(input, RefundExecuteRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.Refund completed =
                accounts().executeChannelRefund(request.refundId(), owner);
        return mapper.valueToTree(RefundGetResponse.found(completed));
    }

    private JsonNode syncRefundChannel(JsonNode input, AuthenticatedContext context) {
        RefundSyncChannelRequest request = read(input, RefundSyncChannelRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.SyncRefundOutcome outcome =
                accounts().syncRefundFromChannel(request.refundId(), owner);
        return mapper.valueToTree(
                new RefundSyncChannelResponse(
                        true,
                        outcome.refundId(),
                        outcome.refunded(),
                        outcome.pending(),
                        outcome.channelRefundId(),
                        outcome.refundState(),
                        outcome.status(),
                        outcome.revision()));
    }

    private JsonNode notifyCompleteRefund(JsonNode input, AuthenticatedContext context) {
        RefundNotifyCompleteRequest request = read(input, RefundNotifyCompleteRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.Refund completed =
                accounts()
                        .markRefundCompleted(
                                request.refundId(),
                                owner,
                                request.expectedRevision(),
                                request.channelRefundId());
        return mapper.valueToTree(RefundGetResponse.found(completed));
    }

    private JsonNode downloadBill(JsonNode input, AuthenticatedContext context) {
        DownloadBillRequest request = read(input, DownloadBillRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.DownloadBillOutcome outcome =
                accounts()
                        .downloadBill(
                                request.accountId(), owner, request.billDate(), request.billType());
        return mapper.valueToTree(toDownloadBillResponse(outcome));
    }

    private JsonNode downloadFundFlow(JsonNode input, AuthenticatedContext context) {
        DownloadBillRequest request = read(input, DownloadBillRequest.class);
        String owner = AppScope.requireOwnerAppCode();
        PaymentAccountAccess.DownloadBillOutcome outcome =
                accounts()
                        .downloadFundFlow(
                                request.accountId(), owner, request.billDate(), request.billType());
        return mapper.valueToTree(toDownloadBillResponse(outcome));
    }

    private static DownloadBillResponse toDownloadBillResponse(
            PaymentAccountAccess.DownloadBillOutcome outcome) {
        return new DownloadBillResponse(
                true,
                outcome.accountId(),
                outcome.billDate(),
                outcome.billType(),
                outcome.delivery(),
                outcome.content(),
                outcome.downloadUrl());
    }

    private PaymentAccountAccess accounts() {
        return pluginContext.service(SERVICE_ACCOUNT, PaymentAccountAccess.class);
    }

    private SecretMaterialAccess secrets() {
        return pluginContext.service(SERVICE_SECRET, SecretMaterialAccess.class);
    }

    private <T> T read(JsonNode input, Class<T> type) {
        try {
            return mapper.treeToValue(input, type);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "Invalid input for " + type.getSimpleName(), exception);
        }
    }

    private record AccountView(
            String accountId,
            String displayName,
            String channel,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            String ownerAppCode,
            String frameworkNodeId,
            String status,
            long revision) {
        static AccountView from(PaymentAccountAccess.Account account) {
            return new AccountView(
                    account.accountId(),
                    account.displayName(),
                    account.channel(),
                    account.merchantNo(),
                    account.channelAppId(),
                    account.notifyUrl(),
                    account.apiSecretRef(),
                    account.certificateSecretRef(),
                    account.ownerAppCode(),
                    account.frameworkNodeId(),
                    account.status(),
                    account.revision());
        }
    }

    private record AccountListRequest(String channel) {}

    private record AccountListResponse(List<AccountView> items) {}

    private record AccountGetRequest(String accountId) {}

    private record AccountGetResponse(
            boolean found,
            String accountId,
            String displayName,
            String channel,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            String ownerAppCode,
            String frameworkNodeId,
            String status,
            Long revision) {
        static AccountGetResponse found(PaymentAccountAccess.Account account) {
            return new AccountGetResponse(
                    true,
                    account.accountId(),
                    account.displayName(),
                    account.channel(),
                    account.merchantNo(),
                    account.channelAppId(),
                    account.notifyUrl(),
                    account.apiSecretRef(),
                    account.certificateSecretRef(),
                    account.ownerAppCode(),
                    account.frameworkNodeId(),
                    account.status(),
                    account.revision());
        }

        static AccountGetResponse missing() {
            return new AccountGetResponse(
                    false, null, null, null, null, null, null, null, null, null, null, null, null);
        }
    }

    private record AccountCreateRequest(
            String accountId,
            String displayName,
            String channel,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            String ownerAppCode) {}

    private record AccountUpdateRequest(
            String accountId,
            String displayName,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            long expectedRevision) {}

    private record AccountDisableRequest(String accountId, long expectedRevision) {}

    private record BindNodeRequest(
            String accountId, String frameworkNodeId, long expectedRevision) {}

    private record ClearNodeRequest(String accountId, long expectedRevision) {}

    private record AccountResolveRequest(
            List<String> scopeRefs, String channel, String channelAppId) {}

    private record AccountResolveResponse(
            boolean configured, String reasonCode, AccountView account) {
        static AccountResolveResponse from(PaymentAccountRules.ResolveOutcome result) {
            return new AccountResolveResponse(
                    result.configured(),
                    result.reasonCode(),
                    result.account() == null ? null : AccountView.from(result.account()));
        }
    }

    private record BindScopeRequest(String scopeRef, String accountId, String sourceNodeId) {}

    private record UnbindScopeRequest(String scopeRef, String accountId, long expectedRevision) {}

    private record ReifyScopeRequest(
            String scopeRef, String accountId, String sourceNodeId, long expectedRevision) {}

    private record MaterializeRelationRequest(
            String scopeRef, String accountId, long expectedRevision) {}

    private record ListBindingsRequest(String scopeRef) {}

    private record BindingView(
            String scopeRef,
            String accountId,
            String ownerAppCode,
            String sourceNodeId,
            String targetNodeId,
            String relationId,
            String status,
            long revision) {
        static BindingView from(PaymentAccountAccess.ScopeBinding binding) {
            return new BindingView(
                    binding.scopeRef(),
                    binding.accountId(),
                    binding.ownerAppCode(),
                    binding.sourceNodeId(),
                    binding.targetNodeId(),
                    binding.relationId(),
                    binding.status(),
                    binding.revision());
        }
    }

    private record BindingListResponse(List<BindingView> items) {}

    private record OrderAcceptRequest(
            String orderId,
            String accountId,
            long amountMinor,
            String currency,
            String subject,
            String bizRef,
            JsonNode payload) {}

    private record OrderAcceptResponse(
            boolean accepted, String orderId, String accountId, String status) {}

    private record OrderGetRequest(String orderId) {}

    private record OrderPrepayRequest(
            String orderId, String buyerRef, String clientIp, String payMode) {}

    private record OrderPrepayResponse(
            boolean accepted,
            String orderId,
            String prepayId,
            String clientParamsJson,
            String status,
            long revision) {}

    private record OrderChargeCodeRequest(String orderId, String authCode, String clientIp) {}

    private record OrderChargeCodeResponse(
            boolean accepted,
            String orderId,
            boolean paid,
            boolean pending,
            String channelTradeId,
            String pendingCode,
            String status,
            long revision) {}

    private record OrderSyncChannelRequest(String orderId) {}

    private record OrderSyncChannelResponse(
            boolean accepted,
            String orderId,
            boolean paid,
            boolean pending,
            String channelTradeId,
            String tradeState,
            String status,
            long revision) {}

    private record OrderCloseChannelRequest(String orderId) {}

    private record OrderCloseChannelResponse(
            boolean accepted, String orderId, boolean closed, String status, long revision) {}

    private record OrderCancelChannelRequest(String orderId) {}

    private record OrderCancelChannelResponse(
            boolean accepted, String orderId, boolean cancelled, String status, long revision) {}

    private record OrderNotifyCompleteRequest(
            String orderId, String channelTradeId, long expectedRevision) {}

    private record ChannelIngestNotifyRequest(String accountId, String rawBody) {}

    private record OrderGetResponse(
            boolean found,
            String orderId,
            String accountId,
            Long amountMinor,
            String currency,
            String subject,
            String bizRef,
            String status,
            String channelTradeId,
            Long revision) {
        static OrderGetResponse found(PaymentAccountAccess.Order order) {
            return new OrderGetResponse(
                    true,
                    order.orderId(),
                    order.accountId(),
                    order.amountMinor(),
                    order.currency(),
                    order.subject(),
                    order.bizRef(),
                    order.status(),
                    order.channelTradeId(),
                    order.revision());
        }

        static OrderGetResponse missing() {
            return new OrderGetResponse(
                    false, null, null, null, null, null, null, null, null, null);
        }
    }

    private record RefundAcceptRequest(
            String refundId, String orderId, long amountMinor, String reason, JsonNode payload) {}

    private record RefundAcceptResponse(
            boolean accepted, String refundId, String orderId, String status) {}

    private record RefundGetRequest(String refundId) {}

    private record RefundExecuteRequest(String refundId) {}

    private record RefundSyncChannelRequest(String refundId) {}

    private record RefundSyncChannelResponse(
            boolean accepted,
            String refundId,
            boolean refunded,
            boolean pending,
            String channelRefundId,
            String refundState,
            String status,
            long revision) {}

    private record RefundNotifyCompleteRequest(
            String refundId, String channelRefundId, long expectedRevision) {}

    private record RefundGetResponse(
            boolean found,
            String refundId,
            String orderId,
            Long amountMinor,
            String reason,
            String status,
            String channelRefundId,
            Long revision) {
        static RefundGetResponse found(PaymentAccountAccess.Refund refund) {
            return new RefundGetResponse(
                    true,
                    refund.refundId(),
                    refund.orderId(),
                    refund.amountMinor(),
                    refund.reason(),
                    refund.status(),
                    refund.channelRefundId(),
                    refund.revision());
        }

        static RefundGetResponse missing() {
            return new RefundGetResponse(false, null, null, null, null, null, null, null);
        }
    }

    private record DownloadBillRequest(String accountId, String billDate, String billType) {}

    private record DownloadBillResponse(
            boolean accepted,
            String accountId,
            String billDate,
            String billType,
            String delivery,
            String content,
            String downloadUrl) {}
}
