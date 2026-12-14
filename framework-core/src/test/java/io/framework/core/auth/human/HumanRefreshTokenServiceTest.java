package io.framework.core.auth.human;

import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.Mockito.*;

import io.framework.core.auth.oauth.OAuthTokenService;
class HumanRefreshTokenServiceTest {
    private final DSLContext dsl = mock(DSLContext.class, RETURNS_DEEP_STUBS);
    private final HumanSessionService sessions = mock(HumanSessionService.class);
    private final OAuthTokenService oauthTokens = mock(OAuthTokenService.class);
    private final HumanRefreshTokenService refreshTokens =
        new HumanRefreshTokenService(dsl, sessions, oauthTokens);

    @Test
    void revokeFamilyHardRevokesOAuthGrantsBoundToTheSession() {
        UUID sessionId = UUID.randomUUID();
        when(oauthTokens.revokeGrantsBoundToHumanSession(sessionId)).thenReturn(2);

        refreshTokens.revokeFamily(sessionId);

        verify(oauthTokens).revokeGrantsBoundToHumanSession(sessionId);
    }
}
