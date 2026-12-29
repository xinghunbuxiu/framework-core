package io.framework.payment.internal;

import io.framework.api.payment.PaymentAccountAccess;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * notify 模式占位适配器：禁止 runner 自动 charge/refund（ADR-0086）。 完成路径为 Gate {@code
 * payment.order.notify-complete} / {@code payment.refund.notify-complete}。
 */
@Component
@ConditionalOnProperty(prefix = "framework.payment.channel", name = "mode", havingValue = "notify")
public class NotifyDrivenPaymentChannelAdapter implements PaymentChannelAdapter {
    @Override
    public ChargeResult charge(
            PaymentAccountAccess.Order order, PaymentAccountAccess.Account account) {
        throw new IllegalStateException(
                "framework.payment.channel.mode=notify; use payment.order.notify-complete");
    }

    @Override
    public RefundResult refund(
            PaymentAccountAccess.Refund refund,
            PaymentAccountAccess.Order order,
            PaymentAccountAccess.Account account) {
        throw new IllegalStateException(
                "framework.payment.channel.mode=notify; use payment.refund.notify-complete");
    }
}
