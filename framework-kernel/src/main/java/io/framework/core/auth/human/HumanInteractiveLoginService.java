package io.framework.core.auth.human;

import org.springframework.stereotype.Service;

/**
 * Single application boundary for interactive HUMAN password login.
 * CAPTCHA consumption commits before password authentication, so a valid challenge cannot be
 * replayed after an invalid password attempt.
 */
@Service
public class HumanInteractiveLoginService {
    private final HumanLoginCaptchaService captcha;
    private final HumanIdentityService identities;

    public HumanInteractiveLoginService(HumanLoginCaptchaService captcha, HumanIdentityService identities) {
        this.captcha = captcha;
        this.identities = identities;
    }

    public HumanCredentialDtos.HumanPrincipal authenticate(String identifier, String password,
                                                            String captchaChallengeId, String captchaAnswer) {
        captcha.verifyAndConsume(captchaChallengeId, captchaAnswer);
        return identities.authenticatePassword(identifier, password);
    }
}
