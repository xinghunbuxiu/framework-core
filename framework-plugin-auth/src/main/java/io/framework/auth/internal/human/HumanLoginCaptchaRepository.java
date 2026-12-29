package io.framework.auth.internal.human;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_LOGIN_CAPTCHA;

import io.framework.auth.internal.jooq.tables.records.FwAuthHumanLoginCaptchaRecord;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Persistence boundary for one-time HUMAN login CAPTCHA challenges. */
@Repository
public class HumanLoginCaptchaRepository {
    private final DSLContext dsl;

    public HumanLoginCaptchaRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void insert(UUID id, String answerHash, OffsetDateTime expiresAt) {
        dsl.insertInto(FW_AUTH_HUMAN_LOGIN_CAPTCHA)
                .columns(
                        FW_AUTH_HUMAN_LOGIN_CAPTCHA.ID,
                        FW_AUTH_HUMAN_LOGIN_CAPTCHA.ANSWER_HASH,
                        FW_AUTH_HUMAN_LOGIN_CAPTCHA.EXPIRES_AT)
                .values(id, answerHash, expiresAt)
                .execute();
    }

    public FwAuthHumanLoginCaptchaRecord findForUpdate(UUID id) {
        return dsl.selectFrom(FW_AUTH_HUMAN_LOGIN_CAPTCHA)
                .where(FW_AUTH_HUMAN_LOGIN_CAPTCHA.ID.eq(id))
                .forUpdate()
                .fetchOne();
    }

    public void incrementAttempts(UUID id, int attempts) {
        dsl.update(FW_AUTH_HUMAN_LOGIN_CAPTCHA)
                .set(FW_AUTH_HUMAN_LOGIN_CAPTCHA.ATTEMPTS, attempts)
                .where(FW_AUTH_HUMAN_LOGIN_CAPTCHA.ID.eq(id))
                .execute();
    }

    public void consume(UUID id, OffsetDateTime consumedAt) {
        dsl.update(FW_AUTH_HUMAN_LOGIN_CAPTCHA)
                .set(FW_AUTH_HUMAN_LOGIN_CAPTCHA.CONSUMED_AT, consumedAt)
                .where(FW_AUTH_HUMAN_LOGIN_CAPTCHA.ID.eq(id))
                .execute();
    }

    /** Deletes the oldest expired operational rows in a bounded batch. */
    public int purgeExpired(OffsetDateTime cutoff, int limit) {
        var expiredIds =
                dsl.select(FW_AUTH_HUMAN_LOGIN_CAPTCHA.ID)
                        .from(FW_AUTH_HUMAN_LOGIN_CAPTCHA)
                        .where(FW_AUTH_HUMAN_LOGIN_CAPTCHA.EXPIRES_AT.lt(cutoff))
                        .orderBy(FW_AUTH_HUMAN_LOGIN_CAPTCHA.EXPIRES_AT.asc())
                        .limit(limit);
        return dsl.deleteFrom(FW_AUTH_HUMAN_LOGIN_CAPTCHA)
                .where(FW_AUTH_HUMAN_LOGIN_CAPTCHA.ID.in(expiredIds))
                .execute();
    }
}
