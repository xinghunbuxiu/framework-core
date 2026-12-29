package io.framework.auth.internal.human;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.api.auth.HumanLoginMethod;
import io.framework.api.auth.HumanPrincipal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class HumanLoginMethodsTest {
    @Test
    void acceptsAnIndependentlyProvidedLoginMethodWithoutChangingTheDispatcher() {
        HumanLoginMethod email = mock(HumanLoginMethod.class);
        when(email.methodId()).thenReturn("company-email");
        HumanPrincipal verified = new HumanPrincipal(UUID.randomUUID(), UUID.randomUUID(), 3, 4);
        var attempt = new HumanLoginMethod.Attempt("person@example.test", "one-time-proof");
        when(email.authenticate(attempt)).thenReturn(verified);
        HumanLoginMethods methods = new HumanLoginMethods(List.of(email));
        assertThat(methods.authenticate("company-email", attempt)).isEqualTo(verified);
        assertThatThrownBy(() -> methods.authenticate("unknown", attempt))
                .isInstanceOf(ResponseStatusException.class);
        verify(email, times(1)).authenticate(attempt);
    }

    @Test
    void rejectsConflictingProvidersAndUnverifiedLoginResults() {
        HumanLoginMethod first = mock(HumanLoginMethod.class);
        HumanLoginMethod second = mock(HumanLoginMethod.class);
        when(first.methodId()).thenReturn("company-sms");
        when(second.methodId()).thenReturn("company-sms");
        assertThatThrownBy(() -> new HumanLoginMethods(List.of(first, second)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Duplicate");
        assertThatThrownBy(
                        () ->
                                new HumanLoginMethods(List.of(first))
                                        .authenticate(
                                                "company-sms",
                                                new HumanLoginMethod.Attempt("phone", "proof")))
                .isInstanceOf(ResponseStatusException.class);
    }
}
