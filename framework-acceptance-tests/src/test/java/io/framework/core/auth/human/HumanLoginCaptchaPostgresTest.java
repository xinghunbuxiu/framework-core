package io.framework.core.auth.human;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.auth.internal.human.HumanLoginCaptchaService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.testing.PostgresTestDatabase;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class HumanLoginCaptchaPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_login_captcha");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add(
                "framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
    }

    @Autowired HumanLoginCaptchaService captcha;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clearChallenges() {
        jdbc.update("DELETE FROM fw_auth_human_login_captcha");
    }

    @Test
    void concurrentReplayAllowsExactlyOneConsumer() throws Exception {
        UUID challengeId =
                insertChallenge(
                        "ABCDE", 0, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5), null);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var attempt =
                    (java.util.concurrent.Callable<Boolean>)
                            () -> {
                                ready.countDown();
                                if (!start.await(10, TimeUnit.SECONDS))
                                    throw new IllegalStateException("start timeout");
                                try {
                                    captcha.verifyAndConsume(challengeId.toString(), "ABCDE");
                                    return true;
                                } catch (ResponseStatusException expectedReplayRejection) {
                                    return false;
                                }
                            };
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(
                            java.util.List.of(
                                    first.get(10, TimeUnit.SECONDS),
                                    second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertThat(
                            jdbc.queryForObject(
                                    """
                SELECT COUNT(*) FROM fw_auth_human_login_captcha
                WHERE id=? AND consumed_at IS NOT NULL
                """,
                                    Integer.class,
                                    challengeId))
                    .isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void rejectedAnswerCommitsAttemptCountAndEnforcesLimit() throws Exception {
        UUID challengeId =
                insertChallenge(
                        "ABCDE", 0, OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5), null);

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertThatThrownBy(() -> captcha.verifyAndConsume(challengeId.toString(), "ZZZZZ"))
                    .isInstanceOf(ResponseStatusException.class);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT attempts FROM fw_auth_human_login_captcha WHERE id=?",
                                    Integer.class,
                                    challengeId))
                    .isEqualTo(attempt);
        }
        assertThatThrownBy(() -> captcha.verifyAndConsume(challengeId.toString(), "ABCDE"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void purgeDeletesOnlyRowsOlderThanCutoff() throws Exception {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        UUID expired = insertChallenge("ABCDE", 0, now.minusHours(2), null);
        UUID retained = insertChallenge("FGHJK", 0, now.minusMinutes(10), null);

        assertThat(captcha.purgeExpired(now.minusHours(1), 10)).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_auth_human_login_captcha WHERE id=?",
                                Integer.class,
                                expired))
                .isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_auth_human_login_captcha WHERE id=?",
                                Integer.class,
                                retained))
                .isEqualTo(1);
    }

    private UUID insertChallenge(
            String answer, int attempts, OffsetDateTime expiresAt, OffsetDateTime consumedAt)
            throws Exception {
        UUID id = UUID.randomUUID();
        String hash =
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(answer.getBytes(StandardCharsets.UTF_8)));
        jdbc.update(
                """
            INSERT INTO fw_auth_human_login_captcha
                (id, answer_hash, attempts, expires_at, consumed_at)
            VALUES (?, ?, ?, ?, ?)
            """,
                id,
                hash,
                attempts,
                expiresAt,
                consumedAt);
        return id;
    }
}
