package io.framework.payment.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.payment.PaymentAccountAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class PaymentNotifyGuardTest {

    @Test
    void acceptsMatchingAmountAndCurrency() {
        PaymentAccountAccess.Order order = order("ACCEPTED", 199L, "CNY", null);
        PaymentChannelAdapter.NotifyResult notified =
                new PaymentChannelAdapter.NotifyResult("ord_1", "trade_1", 199L, "CNY");
        PaymentNotifyGuard.requireAmountMatches(order, notified);
    }

    @Test
    void rejectsAmountMismatch() {
        PaymentAccountAccess.Order order = order("ACCEPTED", 199L, "CNY", null);
        PaymentChannelAdapter.NotifyResult notified =
                new PaymentChannelAdapter.NotifyResult("ord_1", "trade_1", 200L, "CNY");
        assertThatThrownBy(() -> PaymentNotifyGuard.requireAmountMatches(order, notified))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("amount mismatch");
    }

    @Test
    void rejectsCurrencyMismatch() {
        PaymentAccountAccess.Order order = order("ACCEPTED", 199L, "CNY", null);
        PaymentChannelAdapter.NotifyResult notified =
                new PaymentChannelAdapter.NotifyResult("ord_1", "trade_1", 199L, "USD");
        assertThatThrownBy(() -> PaymentNotifyGuard.requireAmountMatches(order, notified))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("currency mismatch");
    }

    @Test
    void detectsIdempotentCompletedReplay() {
        PaymentAccountAccess.Order completed = order("COMPLETED", 199L, "CNY", "trade_1");
        PaymentChannelAdapter.NotifyResult same =
                new PaymentChannelAdapter.NotifyResult("ord_1", "trade_1", 199L, "CNY");
        PaymentChannelAdapter.NotifyResult other =
                new PaymentChannelAdapter.NotifyResult("ord_1", "trade_2", 199L, "CNY");
        assertThat(PaymentNotifyGuard.isIdempotentCompletedReplay(completed, same)).isTrue();
        assertThat(PaymentNotifyGuard.isIdempotentCompletedReplay(completed, other)).isFalse();
        assertThat(
                        PaymentNotifyGuard.isIdempotentCompletedReplay(
                                order("ACCEPTED", 199L, "CNY", null), same))
                .isFalse();
    }

    private static PaymentAccountAccess.Order order(
            String status, long amountMinor, String currency, String channelTradeId) {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        return new PaymentAccountAccess.Order(
                "ord_1",
                "acct_1",
                "app.a",
                amountMinor,
                currency,
                "lunch",
                null,
                "{}",
                status,
                channelTradeId,
                1L,
                now,
                now);
    }
}
