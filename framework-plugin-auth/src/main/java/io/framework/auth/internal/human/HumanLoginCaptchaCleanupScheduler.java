package io.framework.auth.internal.human;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Bounded cleanup for expired CAPTCHA operational rows; authentication audit is unaffected. */
@Component
public class HumanLoginCaptchaCleanupScheduler {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(HumanLoginCaptchaCleanupScheduler.class);

    private final HumanLoginCaptchaService captcha;

    private final Clock clock;

    private final Duration retention;

    private final int batchSize;

    public HumanLoginCaptchaCleanupScheduler(
            HumanLoginCaptchaService captcha,
            Clock clock,
            @Value("${framework.auth.login-captcha-retention:PT1H}") Duration retention,
            @Value("${framework.auth.login-captcha-cleanup-batch-size:500}") int batchSize) {
        if (retention == null || retention.isNegative() || retention.isZero())
            throw new IllegalArgumentException(
                    "framework.auth.login-captcha-retention must be positive");
        if (retention.compareTo(Duration.ofDays(7)) > 0)
            throw new IllegalArgumentException(
                    "framework.auth.login-captcha-retention must be <= PT168H");
        if (batchSize < 1 || batchSize > 5_000)
            throw new IllegalArgumentException(
                    "framework.auth.login-captcha-cleanup-batch-size must be 1..5000");
        this.captcha = captcha;
        this.clock = clock;
        this.retention = retention;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${framework.auth.login-captcha-cleanup-interval:300000}")
    public void purgeExpiredChallenges() {
        OffsetDateTime cutoff =
                OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).minus(retention);
        int removed = captcha.purgeExpired(cutoff, batchSize);
        if (removed > 0)
            LOGGER.info("Purged {} expired HUMAN login CAPTCHA row(s) before {}", removed, cutoff);
    }
}
