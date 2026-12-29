package io.framework.payment.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class PaymentAccountRulesTest {

    @Test
    void normalizesIdentifiersCurrencyAndBillDate() {
        assertThat(PaymentAccountRules.requireAccountId(" payment.main "))
                .isEqualTo("payment.main");
        assertThat(PaymentAccountRules.requireScopeRef("550e8400-e29b-41d4-a716-446655440000"))
                .isEqualTo("550e8400-e29b-41d4-a716-446655440000");
        assertThat(PaymentAccountRules.requireCurrency(" cny ")).isEqualTo("CNY");
        assertThat(PaymentAccountRules.normalizeBillDate("20261228")).isEqualTo("2026-12-28");
    }

    @Test
    void rejectsMalformedBoundaryValues() {
        assertThatThrownBy(() -> PaymentAccountRules.requireAccountId("Payment.Main"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> PaymentAccountRules.requireCurrency("RMB"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> PaymentAccountRules.normalizeBillDate("28/12/2026"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PaymentAccountRules.normalizeBillDate("2026-02-30"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void defaultsBlankPayloadAndCapsPayloadSize() {
        assertThat(PaymentAccountRules.requirePayload(" ")).isEqualTo("{}");
        assertThatThrownBy(() -> PaymentAccountRules.requirePayload("x".repeat(1_048_577)))
                .isInstanceOf(ResponseStatusException.class);
    }
}
