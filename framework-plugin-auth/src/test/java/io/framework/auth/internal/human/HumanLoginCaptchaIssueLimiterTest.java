package io.framework.auth.internal.human;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class HumanLoginCaptchaIssueLimiterTest {
    @Test
    void rejectsIssuesBeyondConfiguredWindowCapacity() {
        var limiter =
                new HumanLoginCaptchaIssueLimiter(
                        Clock.fixed(Instant.parse("2026-12-28T00:00:00Z"), ZoneOffset.UTC),
                        Duration.ofMinutes(1),
                        2);

        limiter.acquire();
        limiter.acquire();

        assertThatThrownBy(limiter::acquire)
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        error ->
                                assertThat(((ResponseStatusException) error).getStatusCode())
                                        .isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }
}
