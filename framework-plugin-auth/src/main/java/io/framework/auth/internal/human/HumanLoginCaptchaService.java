package io.framework.auth.internal.human;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Issues and consumes short-lived, one-time HUMAN login challenges. */
@Service
public class HumanLoginCaptchaService {
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int ANSWER_LENGTH = 5;
    private static final int MAX_ATTEMPTS = 5;
    private static final int TTL_SECONDS = 300;
    private final HumanLoginCaptchaRepository repository;
    private final HumanLoginCaptchaIssueLimiter issueLimiter;
    private final HumanLoginCaptchaImageRenderer imageRenderer;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public HumanLoginCaptchaService(
            HumanLoginCaptchaRepository repository,
            HumanLoginCaptchaIssueLimiter issueLimiter,
            HumanLoginCaptchaImageRenderer imageRenderer,
            Clock clock) {
        this.repository = repository;
        this.issueLimiter = issueLimiter;
        this.imageRenderer = imageRenderer;
        this.clock = clock;
    }

    @Transactional
    public Challenge issue() {
        issueLimiter.acquire();
        String answer = randomAnswer();
        UUID id = UUID.randomUUID();
        OffsetDateTime expiresAt =
                OffsetDateTime.now(clock)
                        .withOffsetSameInstant(ZoneOffset.UTC)
                        .plusSeconds(TTL_SECONDS);
        repository.insert(id, hash(answer), expiresAt);
        return new Challenge(id, imageRenderer.render(answer), expiresAt);
    }

    /**
     * Locks and consumes a challenge atomically. Authentication failures are deliberately excluded
     * from rollback so failed-attempt increments remain effective.
     */
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void verifyAndConsume(String challengeId, String answer) {
        UUID id;
        try {
            id = UUID.fromString(challengeId);
        } catch (RuntimeException exception) {
            throw unauthorized();
        }
        if (answer == null) throw unauthorized();
        String normalizedAnswer = answer.trim().toUpperCase(Locale.ROOT);
        if (normalizedAnswer.length() != ANSWER_LENGTH) throw unauthorized();
        var row = repository.findForUpdate(id);
        OffsetDateTime now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC);
        if (row == null
                || row.getConsumedAt() != null
                || !row.getExpiresAt().isAfter(now)
                || row.getAttempts() >= MAX_ATTEMPTS) throw unauthorized();
        int attempts = row.getAttempts() + 1;
        if (!MessageDigest.isEqual(
                row.getAnswerHash().getBytes(StandardCharsets.US_ASCII),
                hash(normalizedAnswer).getBytes(StandardCharsets.US_ASCII))) {
            repository.incrementAttempts(id, attempts);
            throw unauthorized();
        }
        repository.consume(id, now);
    }

    /** Deletes only expired challenge rows in a bounded batch. */
    @Transactional
    public int purgeExpired(OffsetDateTime cutoff, int limit) {
        if (cutoff == null) throw new IllegalArgumentException("cutoff is required");
        if (limit < 1 || limit > 5_000) throw new IllegalArgumentException("limit must be 1..5000");
        return repository.purgeExpired(cutoff, limit);
    }

    private String randomAnswer() {
        StringBuilder value = new StringBuilder(ANSWER_LENGTH);
        for (int index = 0; index < ANSWER_LENGTH; index++)
            value.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return value.toString();
    }

    private String hash(String value) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte item : digest) hex.append(String.format("%02x", item));
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 is required by the Framework runtime", exception);
        }
    }

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "Human login challenge is invalid");
    }

    public record Challenge(UUID challengeId, String imageDataUri, OffsetDateTime expiresAt) {}
}
