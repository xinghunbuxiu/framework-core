package io.framework.core.auth.human;

import io.framework.core.observability.RuntimeEventRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HumanTokenControllerTest {
    private final HumanIdentityService identities = mock(HumanIdentityService.class);
    private final HumanTokenService tokens = mock(HumanTokenService.class);
    private final RuntimeEventRecorder runtimeEvents = mock(RuntimeEventRecorder.class);
    private final HumanTokenController controller = new HumanTokenController(identities, tokens);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "runtimeEvents", runtimeEvents);
    }

    @Test
    void successfulJsonLoginRecordsOnlyStableHumanLifecycleFields() {
        UUID humanNodeId = UUID.randomUUID();
        var principal = new HumanCredentialDtos.HumanPrincipal(
            humanNodeId, UUID.randomUUID(), 1L, 1L);
        var issued = new HumanTokenService.TokenIssue(
            "access-token-value", "Bearer", 300, UUID.randomUUID(), "refresh-token-value");
        when(identities.authenticatePassword("person@example.test", "password"))
            .thenReturn(principal);
        when(tokens.issue(principal)).thenReturn(issued);

        var result = controller.login(
            new HumanTokenController.LoginRequest("person@example.test", "password"));

        assertThat(result).isSameAs(issued);
        verify(runtimeEvents).recordAuthEvent(
            isNull(), eq("AUTH"), eq("HUMAN_LOGIN"),
            eq(RuntimeEventRecorder.Outcome.SUCCEEDED), eq("LOGIN_OK"),
            eq(humanNodeId), isNull(), eq(HttpStatus.OK.value()));
        verifyNoMoreInteractions(runtimeEvents);
    }

    @Test
    void rejectedJsonLoginRecordsGenericReasonWithoutLeakingCredentials() {
        when(identities.authenticatePassword("person@example.test", "wrong-password"))
            .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> controller.login(
            new HumanTokenController.LoginRequest("person@example.test", "wrong-password")))
            .isInstanceOf(ResponseStatusException.class);

        verify(runtimeEvents).recordAuthEvent(
            isNull(), eq("AUTH"), eq("HUMAN_LOGIN"),
            eq(RuntimeEventRecorder.Outcome.REJECTED), eq("LOGIN_FAILED"),
            isNull(), isNull(), eq(HttpStatus.UNAUTHORIZED.value()));
        verifyNoInteractions(tokens);
        verifyNoMoreInteractions(runtimeEvents);
    }
}
