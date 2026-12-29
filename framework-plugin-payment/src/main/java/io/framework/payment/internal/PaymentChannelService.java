package io.framework.payment.internal;

import static io.framework.payment.internal.PaymentAccountRules.normalizeBillDate;
import static io.framework.payment.internal.PaymentAccountRules.requireAccountId;
import static io.framework.payment.internal.PaymentAccountRules.requireOrderId;
import static io.framework.payment.internal.PaymentAccountRules.requireOwnerAppCode;
import static io.framework.payment.internal.PaymentAccountRules.requireRefundId;

import io.framework.api.payment.PaymentAccountAccess.Account;
import io.framework.api.payment.PaymentAccountAccess.CancelChannelOutcome;
import io.framework.api.payment.PaymentAccountAccess.ChargeCodeOutcome;
import io.framework.api.payment.PaymentAccountAccess.CloseChannelOutcome;
import io.framework.api.payment.PaymentAccountAccess.DownloadBillOutcome;
import io.framework.api.payment.PaymentAccountAccess.Order;
import io.framework.api.payment.PaymentAccountAccess.PrepayOutcome;
import io.framework.api.payment.PaymentAccountAccess.Refund;
import io.framework.api.payment.PaymentAccountAccess.SyncChannelOutcome;
import io.framework.api.payment.PaymentAccountAccess.SyncRefundOutcome;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Channel orchestration without a database transaction. Persistence collaborators use short
 * transactions; a failed external call leaves accepted work retryable, and results are written with
 * owner/status/revision checks.
 */
@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class PaymentChannelService {

    private final PaymentAccountStore accounts;

    private final PaymentOrderService orders;

    private final PaymentRefundService refunds;

    private final ObjectProvider<PaymentChannelAdapter> channels;

    public PaymentChannelService(
            PaymentAccountStore accounts,
            PaymentOrderService orders,
            PaymentRefundService refunds,
            ObjectProvider<PaymentChannelAdapter> channels) {
        this.accounts = accounts;
        this.orders = orders;
        this.refunds = refunds;
        this.channels = channels;
    }

    public PrepayOutcome prepayOrder(
            String orderId, String ownerAppCode, String buyerRef, String clientIp, String payMode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order =
                orders.findOrder(requireOrderId(orderId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "order not found"));
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        Account account =
                accounts.findActive(order.accountId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        String mode = PaymentPayModes.require(payMode);
        if (PaymentPayModes.JSAPI.equals(mode) && (buyerRef == null || buyerRef.isBlank()))
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "buyerRef is required for JSAPI");
        PaymentChannelAdapter.PrepayResult prepaid =
                requireChannel().prepay(order, account, buyerRef, clientIp, mode);
        return new PrepayOutcome(
                order.orderId(),
                prepaid.prepayId(),
                prepaid.clientParamsJson(),
                order.status(),
                order.revision());
    }

    public Order completeFromChannelNotify(String accountId, String ownerAppCode, String rawBody) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Account account =
                accounts.findActive(requireAccountId(accountId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "account not found"));
        PaymentChannelAdapter.NotifyResult notified =
                requireChannel().verifyNotify(account, rawBody);
        Order order =
                orders.findOrder(notified.orderId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "order not found"));
        if (!account.accountId().equals(order.accountId()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "notify account mismatch");
        PaymentNotifyGuard.requireAmountMatches(order, notified);
        if (PaymentNotifyGuard.isIdempotentCompletedReplay(order, notified)) return order;
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "order already completed with different channelTradeId");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        return orders.markOrderCompleted(
                order.orderId(), owner, order.revision(), notified.channelTradeId());
    }

    public ChargeCodeOutcome chargeWithAuthCode(
            String orderId, String ownerAppCode, String authCode, String clientIp) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order =
                orders.findOrder(requireOrderId(orderId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "order not found"));
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            return new ChargeCodeOutcome(
                    order.orderId(),
                    true,
                    false,
                    order.channelTradeId(),
                    null,
                    order.status(),
                    order.revision());
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        if (authCode == null || authCode.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "authCode is required");
        Account account =
                accounts.findActive(order.accountId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        PaymentChannelAdapter.ChargeCodeResult charged =
                requireChannel().chargeCode(order, account, authCode, clientIp);
        if (charged.paid()) {
            Order completed =
                    orders.markOrderCompleted(
                            order.orderId(), owner, order.revision(), charged.channelTradeId());
            return new ChargeCodeOutcome(
                    completed.orderId(),
                    true,
                    false,
                    completed.channelTradeId(),
                    null,
                    completed.status(),
                    completed.revision());
        }
        return new ChargeCodeOutcome(
                order.orderId(),
                false,
                true,
                null,
                charged.pendingCode(),
                order.status(),
                order.revision());
    }

    public SyncChannelOutcome syncFromChannel(String orderId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order =
                orders.findOrder(requireOrderId(orderId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "order not found"));
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            return new SyncChannelOutcome(
                    order.orderId(),
                    true,
                    false,
                    order.channelTradeId(),
                    "COMPLETED",
                    order.status(),
                    order.revision());
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        Account account =
                accounts.findActive(order.accountId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        PaymentChannelAdapter.QueryOrderResult queried =
                requireChannel().queryOrder(order, account);
        if (queried.paid()) {
            Order completed =
                    orders.markOrderCompleted(
                            order.orderId(), owner, order.revision(), queried.channelTradeId());
            return new SyncChannelOutcome(
                    completed.orderId(),
                    true,
                    false,
                    completed.channelTradeId(),
                    queried.tradeState(),
                    completed.status(),
                    completed.revision());
        }
        return new SyncChannelOutcome(
                order.orderId(),
                false,
                queried.pending(),
                null,
                queried.tradeState(),
                order.status(),
                order.revision());
    }

    public CloseChannelOutcome closeOnChannel(String orderId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order =
                orders.findOrder(requireOrderId(orderId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "order not found"));
        if (PaymentCodes.ORDER_FAILED.equals(order.status()))
            return new CloseChannelOutcome(order.orderId(), true, order.status(), order.revision());
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "completed order cannot be closed");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        Account account =
                accounts.findActive(order.accountId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        requireChannel().closeOrder(order, account);
        Order failed = orders.markOrderFailed(order.orderId(), owner, order.revision());
        return new CloseChannelOutcome(failed.orderId(), true, failed.status(), failed.revision());
    }

    public CancelChannelOutcome cancelOnChannel(String orderId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Order order =
                orders.findOrder(requireOrderId(orderId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "order not found"));
        if (PaymentCodes.ORDER_FAILED.equals(order.status()))
            return new CancelChannelOutcome(
                    order.orderId(), true, order.status(), order.revision());
        if (PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "completed order cannot be cancelled");
        if (!PaymentCodes.ORDER_ACCEPTED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be ACCEPTED");
        Account account =
                accounts.findActive(order.accountId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        requireChannel().cancelOrder(order, account);
        Order failed = orders.markOrderFailed(order.orderId(), owner, order.revision());
        return new CancelChannelOutcome(failed.orderId(), true, failed.status(), failed.revision());
    }

    private PaymentChannelAdapter requireChannel() {
        PaymentChannelAdapter adapter = channels.getIfAvailable();
        if (adapter == null)
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "PaymentChannelAdapter is not configured");
        return adapter;
    }

    public Refund executeChannelRefund(String refundId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Refund refund =
                refunds.findRefund(requireRefundId(refundId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "refund not found"));
        if (!PaymentCodes.REFUND_ACCEPTED.equals(refund.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "refund must be ACCEPTED");
        Order order =
                orders.findOrder(refund.orderId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "order not found"));
        if (!PaymentCodes.ORDER_COMPLETED.equals(order.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "order must be COMPLETED");
        Account account =
                accounts.findActive(order.accountId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        PaymentChannelAdapter.RefundResult refunded =
                requireChannel().refund(refund, order, account);
        return refunds.markRefundCompleted(
                refund.refundId(), owner, refund.revision(), refunded.channelRefundId());
    }

    public SyncRefundOutcome syncRefundFromChannel(String refundId, String ownerAppCode) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Refund refund =
                refunds.findRefund(requireRefundId(refundId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "refund not found"));
        if (PaymentCodes.REFUND_COMPLETED.equals(refund.status()))
            return new SyncRefundOutcome(
                    refund.refundId(),
                    true,
                    false,
                    refund.channelRefundId(),
                    "COMPLETED",
                    refund.status(),
                    refund.revision());
        if (!PaymentCodes.REFUND_ACCEPTED.equals(refund.status()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "refund must be ACCEPTED");
        Order order =
                orders.findOrder(refund.orderId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "order not found"));
        Account account =
                accounts.findActive(order.accountId(), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        PaymentChannelAdapter.QueryRefundResult queried =
                requireChannel().queryRefund(refund, order, account);
        if (queried.refunded()) {
            Refund completed =
                    refunds.markRefundCompleted(
                            refund.refundId(), owner, refund.revision(), queried.channelRefundId());
            return new SyncRefundOutcome(
                    completed.refundId(),
                    true,
                    false,
                    completed.channelRefundId(),
                    queried.refundState(),
                    completed.status(),
                    completed.revision());
        }
        return new SyncRefundOutcome(
                refund.refundId(),
                false,
                queried.pending(),
                null,
                queried.refundState(),
                refund.status(),
                refund.revision());
    }

    public DownloadBillOutcome downloadBill(
            String accountId, String ownerAppCode, String billDate, String billType) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Account account =
                accounts.findActive(requireAccountId(accountId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        if (billDate == null || billDate.isBlank())
            throw new IllegalArgumentException("billDate is required");
        String normalizedDate = normalizeBillDate(billDate);
        PaymentChannelAdapter.DownloadBillResult downloaded =
                requireChannel().downloadBill(account, normalizedDate, billType);
        return new DownloadBillOutcome(
                account.accountId(),
                normalizedDate,
                downloaded.billType(),
                downloaded.delivery(),
                downloaded.content(),
                downloaded.downloadUrl());
    }

    public DownloadBillOutcome downloadFundFlow(
            String accountId, String ownerAppCode, String billDate, String billType) {
        String owner = requireOwnerAppCode(ownerAppCode);
        Account account =
                accounts.findActive(requireAccountId(accountId), owner)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.CONFLICT, "account inactive"));
        if (billDate == null || billDate.isBlank())
            throw new IllegalArgumentException("billDate is required");
        String normalizedDate = normalizeBillDate(billDate);
        PaymentChannelAdapter.DownloadBillResult downloaded =
                requireChannel().downloadFundFlow(account, normalizedDate, billType);
        return new DownloadBillOutcome(
                account.accountId(),
                normalizedDate,
                downloaded.billType(),
                downloaded.delivery(),
                downloaded.content(),
                downloaded.downloadUrl());
    }
}
