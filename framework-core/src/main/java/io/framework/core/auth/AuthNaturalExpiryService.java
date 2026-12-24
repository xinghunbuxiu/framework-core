package io.framework.core.auth;

import io.framework.core.auth.human.HumanRefreshTokenService;
import io.framework.core.auth.human.HumanSessionService;
import io.framework.core.auth.oauth.OAuthTokenService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists natural expiry transitions for HUMAN session / refresh and OAuth grant (ADR-0169).
 */
@Service
public class AuthNaturalExpiryService {
    private final HumanSessionService sessions;
    private final HumanRefreshTokenService refreshTokens;
    private final OAuthTokenService oauthTokens;

    public AuthNaturalExpiryService(HumanSessionService sessions,
                                    HumanRefreshTokenService refreshTokens,
                                    OAuthTokenService oauthTokens) {
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.oauthTokens = oauthTokens;
    }

    /**
     * @return number of sessions transitioned ACTIVE → EXPIRED
     */
    @Transactional
    public int expireDue() {
        var expiredSessions = sessions.expireDue();
        for (HumanSessionService.ExpiredSession session : expiredSessions) {
            refreshTokens.expireActiveForSession(session.sessionId(), session.humanNodeId());
            oauthTokens.expireGrantsBoundToHumanSession(session.sessionId());
        }
        oauthTokens.expireDueGrants();
        return expiredSessions.size();
    }
}
