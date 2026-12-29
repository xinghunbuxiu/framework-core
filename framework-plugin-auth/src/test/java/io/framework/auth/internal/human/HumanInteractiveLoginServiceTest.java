package io.framework.auth.internal.human;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class HumanInteractiveLoginServiceTest {
    private final HumanLoginCaptchaService captcha = mock(HumanLoginCaptchaService.class);
    private final HumanIdentityService identities = mock(HumanIdentityService.class);
    private final HumanInteractiveLoginService login =
            new HumanInteractiveLoginService(
                    captcha,
                    new HumanLoginMethods(java.util.List.of(new PasswordLoginMethod(identities))));

    @Test
    void consumesCaptchaBeforeAuthenticatingPassword() {
        var principal =
                new io.framework.api.auth.HumanPrincipal(
                        UUID.randomUUID(), UUID.randomUUID(), 1L, 1L);
        when(identities.authenticatePassword("admin", "password")).thenReturn(principal);

        login.authenticate("admin", "password", "challenge", "ABCDE");

        var order = inOrder(captcha, identities);
        order.verify(captcha).verifyAndConsume("challenge", "ABCDE");
        order.verify(identities).authenticatePassword("admin", "password");
    }

    @Test
    void invalidCaptchaNeverReachesCredentialAuthentication() {
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED))
                .when(captcha)
                .verifyAndConsume("challenge", "wrong");

        assertThatThrownBy(() -> login.authenticate("admin", "password", "challenge", "wrong"))
                .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(identities);
    }
}
