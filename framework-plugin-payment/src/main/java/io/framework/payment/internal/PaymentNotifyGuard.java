package io.framework.payment.internal;

import io.framework.api.payment.PaymentAccountAccess;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 渠道异步通知账本守卫：金额/币种核对 + COMPLETED 同 tradeId 幂等回放（ADR-0138）。 */
final class PaymentNotifyGuard {
    private PaymentNotifyGuard() {}

    static void requireAmountMatches(
            PaymentAccountAccess.Order order, PaymentChannelAdapter.NotifyResult notified) {
        if (notified.amountMinor() == null)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "notify amountMinor is required");
        if (notified.amountMinor() != order.amountMinor())
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "notify amount mismatch: expected="
                            + order.amountMinor()
                            + " got="
                            + notified.amountMinor());
        if (notified.currency() != null
                && !notified.currency().isBlank()
                && order.currency() != null
                && !notified.currency().equalsIgnoreCase(order.currency()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "notify currency mismatch: expected="
                            + order.currency()
                            + " got="
                            + notified.currency());
    }

    /**
     * @return true 表示订单已 COMPLETED 且 channelTradeId 一致，可安全幂等返回
     */
    static boolean isIdempotentCompletedReplay(
            PaymentAccountAccess.Order order, PaymentChannelAdapter.NotifyResult notified) {
        if (!PaymentCodes.ORDER_COMPLETED.equals(order.status())) return false;
        return notified.channelTradeId() != null
                && notified.channelTradeId().equals(order.channelTradeId());
    }
}
