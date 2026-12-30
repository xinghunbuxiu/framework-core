package io.framework.auth.internal.human;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticationEvents;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

class HumanTokenControllerTest {
    private final HumanInteractiveLoginService interactiveLogin =
            mock(HumanInteractiveLoginService.class);
    private final HumanTokenService tokens = mock(HumanTokenService.class);
    private final HumanLoginCaptchaService loginCaptcha = mock(HumanLoginCaptchaService.class);
    private final AuthenticationEvents runtimeEvents = mock(AuthenticationEvents.class);
    private final HumanTokenController controller =
            new HumanTokenController(interactiveLogin, tokens, loginCaptcha);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "runtimeEvents", runtimeEvents);
    }

    @Test
    void successfulJsonLoginRecordsOnlyStableHumanLifecycleFields() {
        UUID humanNodeId = UUID.randomUUID();
        var principal =
                new io.framework.api.auth.HumanPrincipal(humanNodeId, UUID.randomUUID(), 1L, 1L);
        var issued =
                new HumanTokenService.TokenIssue(
                        "access-token-value",
                        "Bearer",
                        300,
                        UUID.randomUUID(),
                        "refresh-token-value");
        when(interactiveLogin.authenticate("person@example.test", "password", "challenge", "ABCDE"))
                .thenReturn(principal);
        when(tokens.issue(principal)).thenReturn(issued);

        var result =
                controller.login(
                        new HumanTokenController.LoginRequest(
                                "person@example.test", "password", "challenge", "ABCDE"));

        assertThat(result).isSameAs(issued);
        verify(runtimeEvents)
                .recordAuthEvent(
                        isNull(),
                        eq("AUTH"),
                        eq("HUMAN_LOGIN"),
                        eq(AuthenticationEvents.Outcome.SUCCEEDED),
                        eq("LOGIN_OK"),
                        eq(humanNodeId),
                        isNull(),
                        eq(HttpStatus.OK.value()));
        verifyNoMoreInteractions(runtimeEvents);
    }

    @Test
    void rejectedJsonLoginRecordsGenericReasonWithoutLeakingCredentials() {
        when(interactiveLogin.authenticate(
                        "person@example.test", "wrong-password", "challenge", "ABCDE"))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(
                        () ->
                                controller.login(
                                        new HumanTokenController.LoginRequest(
                                                "person@example.test",
                                                "wrong-password",
                                                "challenge",
                                                "ABCDE")))
                .isInstanceOf(ResponseStatusException.class);

        verify(runtimeEvents)
                .recordAuthEvent(
                        isNull(),
                        eq("AUTH"),
                        eq("HUMAN_LOGIN"),
                        eq(AuthenticationEvents.Outcome.REJECTED),
                        eq("LOGIN_FAILED"),
                        isNull(),
                        isNull(),
                        eq(HttpStatus.UNAUTHORIZED.value()));
        verifyNoInteractions(tokens);
        verifyNoMoreInteractions(runtimeEvents);
    }

    @Test
    void captchaResponseIsNeverCached() {
        var challenge =
                new HumanLoginCaptchaService.Challenge(
                        UUID.randomUUID(),
                        "data:image/svg+xml;base64,rendered",
                        OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5));
        when(loginCaptcha.issue()).thenReturn(challenge);

        var response = controller.captcha();

        assertThat(response.getBody()).isSameAs(challenge);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void selfSessionReturnsOnlyVerifiedIdentityAndSessionWithoutCaching() {
        var info = new HumanTokenService.HumanSessionInfo(UUID.randomUUID(), UUID.randomUUID());
        when(tokens.currentSession("Bearer human-token")).thenReturn(info);

        var response = controller.session("Bearer human-token");

        assertThat(response.getBody()).isEqualTo(info);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        var json = new ObjectMapper().valueToTree(response.getBody());
        assertThat(json.size()).isEqualTo(2);
        assertThat(json.path("humanNodeId").asText()).isEqualTo(info.humanNodeId().toString());
        assertThat(json.path("sessionId").asText()).isEqualTo(info.sessionId().toString());
        verify(tokens).currentSession("Bearer human-token");
    }

    @Test
    void selfSessionRequiresBearerAndPreservesAuthenticationRejection() {
        for (String authorization : new String[] {null, "", "Basic invalid", "Bearer", "Bearer "}) {
            assertThatThrownBy(() -> controller.session(authorization))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(
                            error ->
                                    assertThat(((ResponseStatusException) error).getStatusCode())
                                            .isEqualTo(HttpStatus.UNAUTHORIZED));
        }
        verifyNoInteractions(tokens);
        when(tokens.currentSession("Bearer rejected-token"))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> controller.session("Bearer rejected-token"))
                .isInstanceOf(ResponseStatusException.class);
    }
}
