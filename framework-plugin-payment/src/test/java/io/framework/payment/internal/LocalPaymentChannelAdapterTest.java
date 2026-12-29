package io.framework.payment.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.framework.api.payment.PaymentAccountAccess;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class LocalPaymentChannelAdapterTest {
    private final LocalPaymentChannelAdapter adapter = new LocalPaymentChannelAdapter();

    @Test
    void chargeAndRefundUseLocalPrefixedIds() {
        PaymentAccountAccess.Order order =
                new PaymentAccountAccess.Order(
                        "ord_9",
                        "pay.store",
                        "app.a",
                        10L,
                        "CNY",
                        null,
                        null,
                        "{}",
                        "ACCEPTED",
                        null,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        PaymentAccountAccess.Account account =
                new PaymentAccountAccess.Account(
                        "pay.store",
                        "Store",
                        "ALIPAY",
                        "m1",
                        null,
                        null,
                        "sec.a",
                        null,
                        "app.a",
                        null,
                        "ACTIVE",
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        PaymentAccountAccess.Refund refund =
                new PaymentAccountAccess.Refund(
                        "rfd_9",
                        "ord_9",
                        "app.a",
                        5L,
                        null,
                        "{}",
                        "ACCEPTED",
                        null,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());

        assertThat(adapter.charge(order, account).channelTradeId()).isEqualTo("local_ord_9");
        assertThat(adapter.refund(refund, order, account).channelRefundId())
                .isEqualTo("local_rfd_9");
    }
}
