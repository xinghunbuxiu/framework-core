package io.framework.core.auth.human;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class HumanInteractiveLoginServiceTest {
    private final HumanLoginCaptchaService captcha = mock(HumanLoginCaptchaService.class);
    private final HumanIdentityService identities = mock(HumanIdentityService.class);
    private final HumanInteractiveLoginService login = new HumanInteractiveLoginService(captcha, identities);

    @Test
    void consumesCaptchaBeforeAuthenticatingPassword() {
        var principal = new HumanCredentialDtos.HumanPrincipal(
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
            .when(captcha).verifyAndConsume("challenge", "wrong");

        assertThatThrownBy(() -> login.authenticate("admin", "password", "challenge", "wrong"))
            .isInstanceOf(ResponseStatusException.class);

        verifyNoInteractions(identities);
    }
}
