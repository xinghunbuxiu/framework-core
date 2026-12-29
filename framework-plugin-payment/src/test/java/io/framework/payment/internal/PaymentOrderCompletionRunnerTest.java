package io.framework.payment.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.payment.PaymentAccountAccess;
import io.framework.api.plugin.PluginRuntimeAccess;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PaymentOrderCompletionRunnerTest {

    @Test
    void marksAcceptedOrdersCompletedWithChannelEvidenceWhenOwnerPluginActive() {
        PaymentAccountService accounts = mock(PaymentAccountService.class);
        PaymentChannelAdapter channel = mock(PaymentChannelAdapter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.payment")).thenReturn(true);
        PaymentAccountAccess.Order accepted =
                new PaymentAccountAccess.Order(
                        "ord_1",
                        "pay.store",
                        "app.a",
                        199L,
                        "CNY",
                        "sku",
                        "biz.1",
                        "{}",
                        "ACCEPTED",
                        null,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        PaymentAccountAccess.Account account = account("pay.store");
        when(accounts.listAcceptedOrders(50)).thenReturn(List.of(accepted));
        when(accounts.findActive("pay.store", "app.a")).thenReturn(Optional.of(account));
        when(channel.charge(accepted, account))
                .thenReturn(new PaymentChannelAdapter.ChargeResult("local_ord_1"));
        PaymentOrderCompletionRunner runner =
                new PaymentOrderCompletionRunner(accounts, channel, lifecycle, 200, 50, "local");
        runner.drainOnce();
        verify(accounts).markOrderCompleted(eq("ord_1"), eq("app.a"), eq(1L), eq("local_ord_1"));
        verify(accounts, never()).markOrderFailed(anyString(), anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        PaymentAccountService accounts = mock(PaymentAccountService.class);
        PaymentChannelAdapter channel = mock(PaymentChannelAdapter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.payment")).thenReturn(false);
        PaymentOrderCompletionRunner runner =
                new PaymentOrderCompletionRunner(accounts, channel, lifecycle, 200, 50, "local");
        runner.drainOnce();
        verify(accounts, never()).listAcceptedOrders(50);
        verify(channel, never()).charge(any(), any());
    }

    @Test
    void skipsDrainWhenNotifyMode() {
        PaymentAccountService accounts = mock(PaymentAccountService.class);
        PaymentChannelAdapter channel = mock(PaymentChannelAdapter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.payment")).thenReturn(true);
        PaymentOrderCompletionRunner runner =
                new PaymentOrderCompletionRunner(accounts, channel, lifecycle, 200, 50, "notify");
        runner.drainOnce();
        verify(accounts, never()).listAcceptedOrders(50);
        verify(channel, never()).charge(any(), any());
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        PaymentAccountService accounts = mock(PaymentAccountService.class);
        PaymentChannelAdapter channel = mock(PaymentChannelAdapter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.payment")).thenReturn(true);
        PaymentAccountAccess.Order accepted =
                new PaymentAccountAccess.Order(
                        "ord_2",
                        "pay.store",
                        "app.a",
                        199L,
                        "CNY",
                        null,
                        null,
                        "{}",
                        "ACCEPTED",
                        null,
                        2L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        PaymentAccountAccess.Account account = account("pay.store");
        when(accounts.listAcceptedOrders(50)).thenReturn(List.of(accepted));
        when(accounts.findActive("pay.store", "app.a")).thenReturn(Optional.of(account));
        when(channel.charge(accepted, account))
                .thenReturn(new PaymentChannelAdapter.ChargeResult("local_ord_2"));
        when(accounts.markOrderCompleted("ord_2", "app.a", 2L, "local_ord_2"))
                .thenThrow(new RuntimeException("boom"));
        PaymentOrderCompletionRunner runner =
                new PaymentOrderCompletionRunner(accounts, channel, lifecycle, 200, 50, "local");
        runner.drainOnce();
        verify(accounts).markOrderFailed(eq("ord_2"), eq("app.a"), eq(2L));
    }

    private static PaymentAccountAccess.Account account(String accountId) {
        return new PaymentAccountAccess.Account(
                accountId,
                "Store",
                "WECHAT",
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
    }
}
