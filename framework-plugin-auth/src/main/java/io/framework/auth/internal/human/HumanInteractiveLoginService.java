package io.framework.auth.internal.human;

import org.springframework.stereotype.Service;

/**
 * Single application boundary for interactive HUMAN password login. CAPTCHA consumption commits
 * before password authentication, so a valid challenge cannot be replayed after an invalid password
 * attempt.
 */
@Service
public class HumanInteractiveLoginService {
    private final HumanLoginCaptchaService captcha;
    private final HumanLoginMethods methods;

    public HumanInteractiveLoginService(
            HumanLoginCaptchaService captcha, HumanLoginMethods methods) {
        this.captcha = captcha;
        this.methods = methods;
    }

    public io.framework.api.auth.HumanPrincipal authenticate(
            String identifier, String password, String captchaChallengeId, String captchaAnswer) {
        return authenticate(
                io.framework.api.auth.HumanLoginMethod.PASSWORD,
                new io.framework.api.auth.HumanLoginMethod.Attempt(identifier, password),
                captchaChallengeId,
                captchaAnswer);
    }

    public io.framework.api.auth.HumanPrincipal authenticate(
            String method,
            io.framework.api.auth.HumanLoginMethod.Attempt attempt,
            String challengeId,
            String answer) {
        captcha.verifyAndConsume(challengeId, answer);
        return methods.authenticate(method, attempt);
    }
}
