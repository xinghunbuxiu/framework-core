package io.framework.payment.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class PaymentCodesTest {

    @Test
    void normalizesChannel() {
        assertThat(PaymentCodes.requireChannel("wechat")).isEqualTo("WECHAT");
        assertThat(PaymentCodes.requireChannel("ALIPAY")).isEqualTo("ALIPAY");
    }

    @Test
    void rejectsUnknownChannel() {
        assertThatThrownBy(() -> PaymentCodes.requireChannel("UNIONPAY"))
                .isInstanceOf(ResponseStatusException.class);
    }
}
