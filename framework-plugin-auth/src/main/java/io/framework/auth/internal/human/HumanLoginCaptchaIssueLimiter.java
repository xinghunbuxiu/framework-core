package io.framework.auth.internal.human;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** In-process circuit guard that bounds CAPTCHA rows created by one Core instance. */
@Component
public class HumanLoginCaptchaIssueLimiter {
    private final Clock clock;
    private final Duration window;
    private final int maxIssues;
    private Instant windowStartedAt;
    private int issued;

    public HumanLoginCaptchaIssueLimiter(
            Clock clock,
            @Value("${framework.auth.login-captcha-issue-window:PT1M}") Duration window,
            @Value("${framework.auth.login-captcha-max-issues-per-window:3000}") int maxIssues) {
        if (window == null || window.isZero() || window.isNegative())
            throw new IllegalArgumentException(
                    "framework.auth.login-captcha-issue-window must be positive");
        if (maxIssues < 1 || maxIssues > 100_000)
            throw new IllegalArgumentException(
                    "framework.auth.login-captcha-max-issues-per-window must be 1..100000");
        this.clock = clock;
        this.window = window;
        this.maxIssues = maxIssues;
    }

    public synchronized void acquire() {
        Instant now = clock.instant();
        if (windowStartedAt == null || !now.isBefore(windowStartedAt.plus(window))) {
            windowStartedAt = now;
            issued = 0;
        }
        if (issued >= maxIssues) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS, "Human login challenge issue rate exceeded");
        }
        issued++;
    }
}
