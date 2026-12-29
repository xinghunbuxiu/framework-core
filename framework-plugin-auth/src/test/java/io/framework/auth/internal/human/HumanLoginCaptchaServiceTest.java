package io.framework.auth.internal.human;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.auth.internal.jooq.tables.records.FwAuthHumanLoginCaptchaRecord;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class HumanLoginCaptchaServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-28T00:00:00Z");
    private final HumanLoginCaptchaRepository repository = mock(HumanLoginCaptchaRepository.class);
    private final HumanLoginCaptchaIssueLimiter limiter = mock(HumanLoginCaptchaIssueLimiter.class);
    private final HumanLoginCaptchaImageRenderer imageRenderer =
            mock(HumanLoginCaptchaImageRenderer.class);
    private final HumanLoginCaptchaService captcha =
            new HumanLoginCaptchaService(
                    repository, limiter, imageRenderer, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void issuePersistsOnlyHashAndReturnsRenderedChallenge() throws Exception {
        when(imageRenderer.render(anyString())).thenReturn("data:image/svg+xml;base64,rendered");

        var challenge = captcha.issue();

        var answer = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(limiter).acquire();
        verify(imageRenderer).render(answer.capture());
        assertThat(answer.getValue()).hasSize(5).containsPattern("^[A-Z2-9]+$");
        verify(repository)
                .insert(
                        challenge.challengeId(),
                        HexFormat.of()
                                .formatHex(
                                        MessageDigest.getInstance("SHA-256")
                                                .digest(
                                                        answer.getValue()
                                                                .getBytes(StandardCharsets.UTF_8))),
                        OffsetDateTime.ofInstant(NOW.plusSeconds(300), ZoneOffset.UTC));
        assertThat(challenge.imageDataUri()).isEqualTo("data:image/svg+xml;base64,rendered");
    }

    @Test
    void successfulAnswerIsConsumedOnce() throws Exception {
        UUID id = UUID.randomUUID();
        when(repository.findForUpdate(id))
                .thenReturn(
                        row(
                                id,
                                "ABCDE",
                                0,
                                OffsetDateTime.ofInstant(NOW.plusSeconds(60), ZoneOffset.UTC),
                                null));

        captcha.verifyAndConsume(id.toString(), "abcde");

        verify(repository).consume(id, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC));
        verify(repository, never()).incrementAttempts(any(), anyInt());
    }

    @Test
    void wrongAnswersIncrementAttemptsUntilLimit() throws Exception {
        UUID id = UUID.randomUUID();
        when(repository.findForUpdate(id))
                .thenReturn(
                        row(
                                id,
                                "ABCDE",
                                3,
                                OffsetDateTime.ofInstant(NOW.plusSeconds(60), ZoneOffset.UTC),
                                null));

        assertThatThrownBy(() -> captcha.verifyAndConsume(id.toString(), "ZZZZZ"))
                .isInstanceOf(ResponseStatusException.class);

        verify(repository).incrementAttempts(id, 4);
        verify(repository, never()).consume(any(), any());
    }

    @Test
    void expiredAndConsumedChallengesAreRejectedWithoutMutation() throws Exception {
        UUID expiredId = UUID.randomUUID();
        when(repository.findForUpdate(expiredId))
                .thenReturn(
                        row(
                                expiredId,
                                "ABCDE",
                                0,
                                OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC),
                                null));

        assertThatThrownBy(() -> captcha.verifyAndConsume(expiredId.toString(), "ABCDE"))
                .isInstanceOf(ResponseStatusException.class);

        verify(repository, never()).incrementAttempts(any(), anyInt());
        verify(repository, never()).consume(any(), any());
    }

    @Test
    void purgeIsBoundedAndValidated() {
        OffsetDateTime cutoff = OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC);
        when(repository.purgeExpired(cutoff, 100)).thenReturn(7);

        captcha.purgeExpired(cutoff, 100);

        verify(repository).purgeExpired(cutoff, 100);
        assertThatThrownBy(() -> captcha.purgeExpired(cutoff, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private FwAuthHumanLoginCaptchaRecord row(
            UUID id,
            String answer,
            int attempts,
            OffsetDateTime expiresAt,
            OffsetDateTime consumedAt)
            throws Exception {
        return new FwAuthHumanLoginCaptchaRecord()
                .setId(id)
                .setAnswerHash(
                        HexFormat.of()
                                .formatHex(
                                        MessageDigest.getInstance("SHA-256")
                                                .digest(answer.getBytes(StandardCharsets.UTF_8))))
                .setAttempts(attempts)
                .setExpiresAt(expiresAt)
                .setConsumedAt(consumedAt);
    }
}
