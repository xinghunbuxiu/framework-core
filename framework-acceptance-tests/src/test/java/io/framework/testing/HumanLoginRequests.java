package io.framework.testing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Prepares a known unused challenge in the isolated database; HTTP still verifies and consumes it.
 */
public final class HumanLoginRequests {
    private HumanLoginRequests() {}

    public static String withCaptcha(JdbcTemplate jdbc, String loginJson) throws Exception {
        String answer = "ABCDE";
        UUID challengeId = UUID.randomUUID();
        String answerHash =
                HexFormat.of()
                        .formatHex(
                                MessageDigest.getInstance("SHA-256")
                                        .digest(answer.getBytes(StandardCharsets.UTF_8)));
        jdbc.update(
                """
                INSERT INTO fw_auth_human_login_captcha
                    (id, answer_hash, attempts, expires_at, consumed_at)
                VALUES (?, ?, 0, CURRENT_TIMESTAMP + INTERVAL '5 minutes', NULL)
                """,
                challengeId,
                answerHash);
        ObjectNode request = (ObjectNode) new ObjectMapper().readTree(loginJson);
        request.put("captchaChallengeId", challengeId.toString());
        request.put("captchaAnswer", answer);
        return request.toString();
    }
}
