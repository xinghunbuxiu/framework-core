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

class PaymentRefundCompletionRunnerTest {

    @Test
    void marksAcceptedRefundsCompletedWithChannelEvidenceWhenOwnerPluginActive() {
        PaymentAccountService accounts = mock(PaymentAccountService.class);
        PaymentChannelAdapter channel = mock(PaymentChannelAdapter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.payment")).thenReturn(true);
        PaymentAccountAccess.Refund accepted =
                new PaymentAccountAccess.Refund(
                        "rfd_1",
                        "ord_1",
                        "app.a",
                        50L,
                        "partial",
                        "{}",
                        "ACCEPTED",
                        null,
                        1L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        PaymentAccountAccess.Order order =
                new PaymentAccountAccess.Order(
                        "ord_1",
                        "pay.store",
                        "app.a",
                        199L,
                        "CNY",
                        null,
                        null,
                        "{}",
                        "COMPLETED",
                        "local_ord_1",
                        2L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        PaymentAccountAccess.Account account = account("pay.store");
        when(accounts.listAcceptedRefunds(50)).thenReturn(List.of(accepted));
        when(accounts.findOrder("ord_1", "app.a")).thenReturn(Optional.of(order));
        when(accounts.findActive("pay.store", "app.a")).thenReturn(Optional.of(account));
        when(channel.refund(accepted, order, account))
                .thenReturn(new PaymentChannelAdapter.RefundResult("local_rfd_1"));
        PaymentRefundCompletionRunner runner =
                new PaymentRefundCompletionRunner(accounts, channel, lifecycle, 200, 50, "local");
        runner.drainOnce();
        verify(accounts).markRefundCompleted(eq("rfd_1"), eq("app.a"), eq(1L), eq("local_rfd_1"));
        verify(accounts, never()).markRefundFailed(anyString(), anyString(), anyLong());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        PaymentAccountService accounts = mock(PaymentAccountService.class);
        PaymentChannelAdapter channel = mock(PaymentChannelAdapter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.payment")).thenReturn(false);
        PaymentRefundCompletionRunner runner =
                new PaymentRefundCompletionRunner(accounts, channel, lifecycle, 200, 50, "local");
        runner.drainOnce();
        verify(accounts, never()).listAcceptedRefunds(50);
        verify(channel, never()).refund(any(), any(), any());
    }

    @Test
    void skipsDrainWhenNotifyMode() {
        PaymentAccountService accounts = mock(PaymentAccountService.class);
        PaymentChannelAdapter channel = mock(PaymentChannelAdapter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.payment")).thenReturn(true);
        PaymentRefundCompletionRunner runner =
                new PaymentRefundCompletionRunner(accounts, channel, lifecycle, 200, 50, "notify");
        runner.drainOnce();
        verify(accounts, never()).listAcceptedRefunds(50);
        verify(channel, never()).refund(any(), any(), any());
    }

    @Test
    void marksFailedWhenCompleteThrows() {
        PaymentAccountService accounts = mock(PaymentAccountService.class);
        PaymentChannelAdapter channel = mock(PaymentChannelAdapter.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.payment")).thenReturn(true);
        PaymentAccountAccess.Refund accepted =
                new PaymentAccountAccess.Refund(
                        "rfd_2",
                        "ord_2",
                        "app.a",
                        50L,
                        null,
                        "{}",
                        "ACCEPTED",
                        null,
                        2L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        PaymentAccountAccess.Order order =
                new PaymentAccountAccess.Order(
                        "ord_2",
                        "pay.store",
                        "app.a",
                        199L,
                        "CNY",
                        null,
                        null,
                        "{}",
                        "COMPLETED",
                        "local_ord_2",
                        2L,
                        OffsetDateTime.now(),
                        OffsetDateTime.now());
        PaymentAccountAccess.Account account = account("pay.store");
        when(accounts.listAcceptedRefunds(50)).thenReturn(List.of(accepted));
        when(accounts.findOrder("ord_2", "app.a")).thenReturn(Optional.of(order));
        when(accounts.findActive("pay.store", "app.a")).thenReturn(Optional.of(account));
        when(channel.refund(accepted, order, account))
                .thenReturn(new PaymentChannelAdapter.RefundResult("local_rfd_2"));
        when(accounts.markRefundCompleted("rfd_2", "app.a", 2L, "local_rfd_2"))
                .thenThrow(new RuntimeException("boom"));
        PaymentRefundCompletionRunner runner =
                new PaymentRefundCompletionRunner(accounts, channel, lifecycle, 200, 50, "local");
        runner.drainOnce();
        verify(accounts).markRefundFailed(eq("rfd_2"), eq("app.a"), eq(2L));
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
