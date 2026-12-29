package io.framework.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.framework.api.payment.PaymentAccountAccess;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class PaymentAccountRulesTest {

    @Test
    void resolvePrefersFirstMatchingPreferredId() {
        List<PaymentAccountAccess.Account> accounts =
                List.of(account("pay.store"), account("pay.merchant"), account("pay.platform"));

        assertEquals(
                "pay.store",
                PaymentAccountRules.resolve(
                                accounts,
                                List.of("pay.store", "pay.merchant", "pay.platform"),
                                null)
                        .account()
                        .accountId());
        assertEquals(
                "pay.merchant",
                PaymentAccountRules.resolve(accounts, List.of("pay.missing", "pay.merchant"), null)
                        .account()
                        .accountId());
        assertEquals(
                "pay.platform",
                PaymentAccountRules.resolve(accounts, List.of("pay.platform"), null)
                        .account()
                        .accountId());
    }

    @Test
    void resolveUnconfiguredWhenNoPreferredHit() {
        List<PaymentAccountAccess.Account> accounts = List.of(account("pay.only"));
        var outcome = PaymentAccountRules.resolve(accounts, List.of("pay.other"), null);
        assertFalse(outcome.configured());
        assertEquals(PaymentAccountRules.REASON_UNCONFIGURED, outcome.reasonCode());
    }

    @Test
    void resolveHonorsChannelAppIdWhenMultiple() {
        List<PaymentAccountAccess.Account> accounts =
                List.of(accountWithApp("pay.a", "app.exact"), accountWithApp("pay.a", null));
        // same id twice shouldn't happen; pick by appId among matches of one id:
        List<PaymentAccountAccess.Account> oneId =
                List.of(
                        accountWithApp("pay.shared", "app.exact"),
                        accountWithApp("pay.shared", "app.other"));
        var hit = PaymentAccountRules.resolve(oneId, List.of("pay.shared"), "app.exact");
        assertTrue(hit.configured());
        assertEquals("app.exact", hit.account().channelAppId());
    }

    private static PaymentAccountAccess.Account account(String id) {
        return accountWithApp(id, null);
    }

    private static PaymentAccountAccess.Account accountWithApp(String id, String channelAppId) {
        OffsetDateTime now = OffsetDateTime.now();
        return new PaymentAccountAccess.Account(
                id,
                id,
                "WECHAT",
                "m1",
                channelAppId,
                null,
                "secret:x",
                null,
                "demo.app",
                null,
                "ACTIVE",
                1L,
                now,
                now);
    }
}
