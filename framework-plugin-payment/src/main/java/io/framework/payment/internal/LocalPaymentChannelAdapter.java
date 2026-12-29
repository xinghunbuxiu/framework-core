package io.framework.payment.internal;

import io.framework.api.payment.PaymentAccountAccess;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** LOCAL 渠道：生成合成 trade/refund id，不访问外网（ADR-0072）。 */
@Component
@ConditionalOnProperty(
        prefix = "framework.payment.channel",
        name = "mode",
        havingValue = "local",
        matchIfMissing = true)
public class LocalPaymentChannelAdapter implements PaymentChannelAdapter {
    @Override
    public ChargeResult charge(
            PaymentAccountAccess.Order order, PaymentAccountAccess.Account account) {
        if (order == null || order.orderId() == null || order.orderId().isBlank())
            throw new IllegalArgumentException("orderId is required");
        return new ChargeResult("local_" + order.orderId().trim());
    }

    @Override
    public RefundResult refund(
            PaymentAccountAccess.Refund refund,
            PaymentAccountAccess.Order order,
            PaymentAccountAccess.Account account) {
        if (refund == null || refund.refundId() == null || refund.refundId().isBlank())
            throw new IllegalArgumentException("refundId is required");
        return new RefundResult("local_" + refund.refundId().trim());
    }
}
