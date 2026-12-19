package io.framework.core.secret;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretRefsTest {

    @Test
    void acceptsOpaqueHandles() {
        assertThat(SecretRefs.requireHandle("secret:demo-http-rest", "secretRef"))
            .isEqualTo("secret:demo-http-rest");
        assertThat(SecretRefs.refKind("certificate:payment-main")).isEqualTo(SecretCodes.KIND_CERTIFICATE);
    }

    @Test
    void rejectsPlaintextLookingValues() {
        // Concatenate so scanners do not treat the fixture as a real Stripe key.
        String stripeShaped = "sk_live_" + "example_not_a_real_credential";
        assertThatThrownBy(() -> SecretRefs.requireHandle(stripeShaped, "secretRef"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> SecretRefs.requireHandle("password=hunter2", "secretRef"))
            .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> SecretRefs.requireHandle("SecretRef/old-style", "secretRef"))
            .isInstanceOf(ResponseStatusException.class);
    }
}
