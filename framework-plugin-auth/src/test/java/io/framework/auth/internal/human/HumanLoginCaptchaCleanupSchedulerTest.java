package io.framework.auth.internal.human;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class HumanLoginCaptchaCleanupSchedulerTest {
    @Test
    void purgesUsingConfiguredRetentionAndBatch() {
        HumanLoginCaptchaService captcha = mock(HumanLoginCaptchaService.class);
        Instant now = Instant.parse("2026-12-28T00:00:00Z");
        var scheduler =
                new HumanLoginCaptchaCleanupScheduler(
                        captcha, Clock.fixed(now, ZoneOffset.UTC), Duration.ofHours(1), 250);

        scheduler.purgeExpiredChallenges();

        verify(captcha)
                .purgeExpired(
                        OffsetDateTime.ofInstant(now.minusSeconds(3600), ZoneOffset.UTC), 250);
    }
}
