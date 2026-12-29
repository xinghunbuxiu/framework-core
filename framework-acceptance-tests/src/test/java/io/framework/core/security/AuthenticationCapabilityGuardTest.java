package io.framework.core.security;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

import io.framework.api.security.DelegatedHumanAuthentication;
import io.framework.api.security.HumanAuthentication;
import io.framework.api.security.ServiceAuthentication;
import java.util.List;
import org.junit.jupiter.api.Test;

class AuthenticationCapabilityGuardTest {
    @Test
    void rejectsMissingAndAmbiguousImplementationsAndAcceptsOneImplementationPerCapability() {
        var service = mock(ServiceAuthentication.class);
        var human = mock(HumanAuthentication.class);
        var delegated = mock(DelegatedHumanAuthentication.class);
        assertThatCode(
                        () ->
                                new AuthenticationCapabilityGuard(
                                        List.of(service), List.of(human), List.of(delegated)))
                .doesNotThrowAnyException();
        assertThatThrownBy(
                        () ->
                                new AuthenticationCapabilityGuard(
                                        List.of(), List.of(human), List.of(delegated)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ServiceAuthentication");
        assertThatThrownBy(
                        () ->
                                new AuthenticationCapabilityGuard(
                                        List.of(service, mock(ServiceAuthentication.class)),
                                        List.of(human),
                                        List.of(delegated)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ServiceAuthentication");
    }
}
