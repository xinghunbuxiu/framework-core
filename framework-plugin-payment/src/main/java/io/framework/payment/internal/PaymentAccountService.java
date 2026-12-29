package io.framework.payment.internal;

import io.framework.api.payment.PaymentAccountAccess;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * Public payment service facade. Account, binding, order, refund and channel responsibilities stay
 * inside this plugin and use their own transaction boundaries.
 */
@Service
public class PaymentAccountService implements PaymentAccountAccess {

    private final PaymentAccountStore accounts;

    private final PaymentScopeBindingService bindings;

    private final PaymentOrderService orders;

    private final PaymentRefundService refunds;

    private final PaymentChannelService channel;

    public PaymentAccountService(
            PaymentAccountStore accounts,
            PaymentScopeBindingService bindings,
            PaymentOrderService orders,
            PaymentRefundService refunds,
            PaymentChannelService channel) {
        this.accounts = accounts;
        this.bindings = bindings;
        this.orders = orders;
        this.refunds = refunds;
        this.channel = channel;
    }

    @Override
    public Account create(
            String accountId,
            String displayName,
            String channel,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            String ownerAppCode) {
        return accounts.create(
                accountId,
                displayName,
                channel,
                merchantNo,
                channelAppId,
                notifyUrl,
                apiSecretRef,
                certificateSecretRef,
                ownerAppCode);
    }

    @Override
    public Account update(
            String accountId,
            String displayName,
            String merchantNo,
            String channelAppId,
            String notifyUrl,
            String apiSecretRef,
            String certificateSecretRef,
            long expectedRevision,
            String ownerAppCode) {
        return accounts.update(
                accountId,
                displayName,
                merchantNo,
                channelAppId,
                notifyUrl,
                apiSecretRef,
                certificateSecretRef,
                expectedRevision,
                ownerAppCode);
    }

    @Override
    public Account disable(String accountId, long expectedRevision, String ownerAppCode) {
        return accounts.disable(accountId, expectedRevision, ownerAppCode);
    }

    @Override
    public Account bindFrameworkNode(
            String accountId, String frameworkNodeId, long expectedRevision, String ownerAppCode) {
        return accounts.bindFrameworkNode(
                accountId, frameworkNodeId, expectedRevision, ownerAppCode);
    }

    @Override
    public Account clearFrameworkNode(
            String accountId, long expectedRevision, String ownerAppCode) {
        return accounts.clearFrameworkNode(accountId, expectedRevision, ownerAppCode);
    }

    @Override
    public List<Account> listActive(String channel, String ownerAppCode) {
        return accounts.listActive(channel, ownerAppCode);
    }

    @Override
    public Optional<Account> findActive(String accountId) {
        return accounts.findActive(accountId);
    }

    @Override
    public Optional<Account> findActive(String accountId, String ownerAppCode) {
        return accounts.findActive(accountId, ownerAppCode);
    }

    @Override
    public ScopeBinding bindScope(
            String scopeRef, String accountId, String ownerAppCode, String sourceNodeId) {
        return bindings.bindScope(scopeRef, accountId, ownerAppCode, sourceNodeId);
    }

    @Override
    public ScopeBinding unbindScope(
            String scopeRef, String accountId, String ownerAppCode, long expectedRevision) {
        return bindings.unbindScope(scopeRef, accountId, ownerAppCode, expectedRevision);
    }

    @Override
    public ScopeBinding reifyScope(
            String scopeRef,
            String accountId,
            String ownerAppCode,
            String sourceNodeId,
            long expectedRevision) {
        return bindings.reifyScope(
                scopeRef, accountId, ownerAppCode, sourceNodeId, expectedRevision);
    }

    @Override
    public ScopeBinding materializeRelation(
            String scopeRef, String accountId, String ownerAppCode, long expectedRevision) {
        return bindings.materializeRelation(scopeRef, accountId, ownerAppCode, expectedRevision);
    }

    @Override
    public List<ScopeBinding> listActiveBindingsByScope(String scopeRef) {
        return bindings.listActiveBindingsByScope(scopeRef);
    }

    @Override
    public Order appendAcceptedOrder(
            String orderId,
            String accountId,
            String ownerAppCode,
            long amountMinor,
            String currency,
            String subject,
            String bizRef,
            String payloadJson) {
        return orders.appendAcceptedOrder(
                orderId,
                accountId,
                ownerAppCode,
                amountMinor,
                currency,
                subject,
                bizRef,
                payloadJson);
    }

    @Override
    public Optional<Order> findOrder(String orderId, String ownerAppCode) {
        return orders.findOrder(orderId, ownerAppCode);
    }

    @Override
    public List<Order> listAcceptedOrders(int limit) {
        return orders.listAcceptedOrders(limit);
    }

    @Override
    public Order markOrderCompleted(
            String orderId, String ownerAppCode, long expectedRevision, String channelTradeId) {
        return orders.markOrderCompleted(orderId, ownerAppCode, expectedRevision, channelTradeId);
    }

    @Override
    public Order markOrderFailed(String orderId, String ownerAppCode, long expectedRevision) {
        return orders.markOrderFailed(orderId, ownerAppCode, expectedRevision);
    }

    @Override
    public PrepayOutcome prepayOrder(
            String orderId, String ownerAppCode, String buyerRef, String clientIp, String payMode) {
        return channel.prepayOrder(orderId, ownerAppCode, buyerRef, clientIp, payMode);
    }

    @Override
    public Order completeFromChannelNotify(String accountId, String ownerAppCode, String rawBody) {
        return channel.completeFromChannelNotify(accountId, ownerAppCode, rawBody);
    }

    @Override
    public ChargeCodeOutcome chargeWithAuthCode(
            String orderId, String ownerAppCode, String authCode, String clientIp) {
        return channel.chargeWithAuthCode(orderId, ownerAppCode, authCode, clientIp);
    }

    @Override
    public SyncChannelOutcome syncFromChannel(String orderId, String ownerAppCode) {
        return channel.syncFromChannel(orderId, ownerAppCode);
    }

    @Override
    public CloseChannelOutcome closeOnChannel(String orderId, String ownerAppCode) {
        return channel.closeOnChannel(orderId, ownerAppCode);
    }

    @Override
    public CancelChannelOutcome cancelOnChannel(String orderId, String ownerAppCode) {
        return channel.cancelOnChannel(orderId, ownerAppCode);
    }

    @Override
    public Refund appendAcceptedRefund(
            String refundId,
            String orderId,
            String ownerAppCode,
            long amountMinor,
            String reason,
            String payloadJson) {
        return refunds.appendAcceptedRefund(
                refundId, orderId, ownerAppCode, amountMinor, reason, payloadJson);
    }

    @Override
    public Optional<Refund> findRefund(String refundId, String ownerAppCode) {
        return refunds.findRefund(refundId, ownerAppCode);
    }

    @Override
    public List<Refund> listAcceptedRefunds(int limit) {
        return refunds.listAcceptedRefunds(limit);
    }

    @Override
    public Refund markRefundCompleted(
            String refundId, String ownerAppCode, long expectedRevision, String channelRefundId) {
        return refunds.markRefundCompleted(
                refundId, ownerAppCode, expectedRevision, channelRefundId);
    }

    @Override
    public Refund markRefundFailed(String refundId, String ownerAppCode, long expectedRevision) {
        return refunds.markRefundFailed(refundId, ownerAppCode, expectedRevision);
    }

    @Override
    public Refund executeChannelRefund(String refundId, String ownerAppCode) {
        return channel.executeChannelRefund(refundId, ownerAppCode);
    }

    @Override
    public SyncRefundOutcome syncRefundFromChannel(String refundId, String ownerAppCode) {
        return channel.syncRefundFromChannel(refundId, ownerAppCode);
    }

    @Override
    public DownloadBillOutcome downloadBill(
            String accountId, String ownerAppCode, String billDate, String billType) {
        return channel.downloadBill(accountId, ownerAppCode, billDate, billType);
    }

    @Override
    public DownloadBillOutcome downloadFundFlow(
            String accountId, String ownerAppCode, String billDate, String billType) {
        return channel.downloadFundFlow(accountId, ownerAppCode, billDate, billType);
    }
}
