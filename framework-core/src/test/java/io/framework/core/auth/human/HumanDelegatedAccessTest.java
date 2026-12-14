package io.framework.core.auth.human;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class HumanDelegatedAccessTest {
    private final HumanSessionService sessions = mock(HumanSessionService.class);
    private final HumanRefreshTokenService refreshTokens = mock(HumanRefreshTokenService.class);
    private final HumanTokenService tokens = new HumanTokenService(
        sessions, refreshTokens, new ObjectMapper(),
        "dGVzdC1zaWduaW5nLWtleS1mb3ItaHVtYW4tdG9rZW5z");

    @Test
    void issueDelegatedAccessRequiresMatchingActiveHumanSession() {
        UUID sessionId = UUID.randomUUID();
        UUID humanId = UUID.randomUUID();
        UUID credentialId = UUID.randomUUID();
        when(sessions.validate(sessionId)).thenReturn(
            new HumanCredentialDtos.HumanPrincipal(humanId, credentialId, 1L, 1L));

        var issued = tokens.issueDelegatedAccess(sessionId, humanId);

        assertThat(issued.accessToken()).isNotBlank();
        assertThat(issued.sessionId()).isEqualTo(sessionId);
        assertThat(issued.refreshToken()).isNull();
        verify(sessions).validate(sessionId);
        verifyNoInteractions(refreshTokens);
    }

    @Test
    void issueDelegatedAccessRejectsRevokedOrMismatchedSessions() {
        UUID sessionId = UUID.randomUUID();
        UUID humanId = UUID.randomUUID();
        doThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid or expired HUMAN session"))
            .when(sessions).validate(sessionId);

        assertThatThrownBy(() -> tokens.issueDelegatedAccess(sessionId, humanId))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED));

        doReturn(new HumanCredentialDtos.HumanPrincipal(UUID.randomUUID(), UUID.randomUUID(), 1L, 1L))
            .when(sessions).validate(sessionId);
        assertThatThrownBy(() -> tokens.issueDelegatedAccess(sessionId, humanId))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED));
        verify(refreshTokens, never()).issue(any());
    }
}
