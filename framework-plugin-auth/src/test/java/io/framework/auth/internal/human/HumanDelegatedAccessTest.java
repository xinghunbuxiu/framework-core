package io.framework.auth.internal.human;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HumanDelegatedAccessTest {
    private final HumanSessionService sessions = mock(HumanSessionService.class);
    private final HumanRefreshTokenService refreshTokens = mock(HumanRefreshTokenService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final HumanTokenService tokens =
            new HumanTokenService(
                    sessions,
                    refreshTokens,
                    mapper,
                    "dGVzdC1zaWduaW5nLWtleS1mb3ItaHVtYW4tdG9rZW5z");

    @Test
    void ordinaryHumanAccessTokenRemainsDistinctFromDelegatedAssertionContract() throws Exception {
        UUID sessionId = UUID.randomUUID();
        UUID humanId = UUID.randomUUID();
        UUID credentialId = UUID.randomUUID();
        var principal = new io.framework.api.auth.HumanPrincipal(humanId, credentialId, 1L, 1L);
        when(sessions.create(principal)).thenReturn(sessionId);
        when(refreshTokens.issue(sessionId)).thenReturn("ordinary-refresh-token");
        when(sessions.validate(sessionId)).thenReturn(principal);

        var issued = tokens.issue(principal);
        String[] parts = issued.accessToken().split("\\.");
        var claims = mapper.readTree(Base64.getUrlDecoder().decode(parts[1]));

        assertThat(claims.path("token_use").asText()).isEqualTo("human_access");
        assertThat(claims.has("aud")).isFalse();
        assertThat(claims.has("service_client_id")).isFalse();
        assertThat(claims.has("oauth_access_token_id")).isFalse();
        assertThat(tokens.validate(issued.accessToken()).humanNodeId()).isEqualTo(humanId);
        verify(sessions).create(principal);
        verify(refreshTokens).issue(sessionId);
    }
}
