package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT;

import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Persistence for OAuth authorization-code exchange outcomes. */
@Repository
public class OAuthAuthorizationCodeAuditRepository {
    private final DSLContext dsl;

    public OAuthAuthorizationCodeAuditRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void append(Event event) {
        dsl.insertInto(FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT)
                .columns(
                        FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT.ID,
                        FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT.AUTHORIZATION_CODE_ID,
                        FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT.GRANT_ID,
                        FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT.CLIENT_ID,
                        FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT.OUTCOME,
                        FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT.REASON_CODE,
                        FW_AUTH_OAUTH_CODE_EXCHANGE_AUDIT_EVENT.CORRELATION_ID)
                .values(
                        UUID.randomUUID(),
                        event.authorizationCodeId(),
                        event.grantId(),
                        event.clientId(),
                        event.outcome(),
                        event.reasonCode(),
                        event.correlationId())
                .execute();
    }

    public record Event(
            UUID authorizationCodeId,
            UUID grantId,
            String clientId,
            String outcome,
            String reasonCode,
            UUID correlationId) {}
}
