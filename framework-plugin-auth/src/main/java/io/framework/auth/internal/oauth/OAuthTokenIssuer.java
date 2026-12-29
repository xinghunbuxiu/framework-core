package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.auth.internal.persistence.IdentityStateTable.FW_NODE;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.val;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.auth.internal.human.HumanCredentialStatus;
import io.framework.auth.internal.human.HumanSessionStatus;
import io.framework.auth.internal.jooq.Tables;
import io.framework.auth.internal.oauth.OAuthTokenIssuer.GrantContext;
import io.framework.auth.internal.oauth.OAuthTokenIssuer.IssuedTokens;
import io.framework.auth.internal.oauth.OAuthTokenService.TokenResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Issues opaque access/refresh token pairs inside the caller's transaction and verifies their
 * locked grant/session snapshot.
 */
@Service
public class OAuthTokenIssuer {

    private final DSLContext dsl;

    private final OAuthTokenCodec codec;

    public OAuthTokenIssuer(DSLContext dsl, ObjectMapper mapper) {
        this.dsl = dsl;
        this.codec = new OAuthTokenCodec(mapper);
    }

    public IssuedTokens issueTokens(
            GrantContext grant, List<String> scopes, RefreshReplacement replacement) {
        String accessToken = codec.randomToken(32);
        long expiresIn = Math.min(ACCESS_TOKEN_TTL_SECONDS, grant.remainingSeconds());
        if (expiresIn < 1) throw unauthorized();
        dsl.insertInto(Tables.FW_AUTH_OAUTH_ACCESS_TOKEN)
                .columns(
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.ID,
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.TOKEN_HASH,
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.GRANT_ID,
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.CLIENT_ID,
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_NODE_ID,
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.HUMAN_SESSION_ID,
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.RESOURCE_URI,
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.SCOPES,
                        Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.EXPIRES_AT)
                .values(
                        UUID.randomUUID(),
                        codec.hash(accessToken),
                        grant.grantId(),
                        grant.clientId(),
                        grant.humanNodeId(),
                        grant.humanSessionId(),
                        grant.resourceUri(),
                        JSONB.valueOf(codec.json(scopes)),
                        OffsetDateTime.now().plusSeconds(expiresIn))
                .execute();
        String refreshToken;
        UUID refreshId;
        UUID familyId;
        if (replacement == null) {
            refreshToken = codec.randomToken(48);
            refreshId = UUID.randomUUID();
            familyId = UUID.randomUUID();
        } else {
            refreshToken = replacement.refreshToken();
            refreshId = replacement.id();
            familyId = replacement.familyId();
        }
        var g = Tables.FW_AUTH_OAUTH_GRANT.as("g");
        int refreshInserted =
                dsl.insertInto(Tables.FW_AUTH_OAUTH_REFRESH_TOKEN)
                        .columns(
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.TOKEN_HASH,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.FAMILY_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.GRANT_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.CLIENT_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_NODE_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.HUMAN_SESSION_ID,
                                Tables.FW_AUTH_OAUTH_REFRESH_TOKEN.EXPIRES_AT)
                        .select(
                                select(
                                                val(refreshId),
                                                val(codec.hash(refreshToken)),
                                                val(familyId),
                                                val(grant.grantId()),
                                                val(grant.clientId()),
                                                val(grant.humanNodeId()),
                                                val(grant.humanSessionId()),
                                                g.EXPIRES_AT)
                                        .from(g)
                                        .where(
                                                g.ID.eq(grant.grantId())
                                                        .and(
                                                                g.STATUS.eq(
                                                                        OAuthGrantStatus.ACTIVE
                                                                                .code()))))
                        .execute();
        if (refreshInserted != 1)
            throw new IllegalStateException(
                    "OAuth refresh token could not be persisted for the active grant");
        return new IssuedTokens(
                new TokenResponse(
                        accessToken,
                        OAuthCodes.TOKEN_TYPE_BEARER,
                        expiresIn,
                        refreshToken,
                        String.join(" ", scopes),
                        grant.resourceUri()),
                refreshId);
    }

    public GrantContext activeGrant(UUID grantId, String clientId, String resourceUri) {
        var g = Tables.FW_AUTH_OAUTH_GRANT.as("g");
        var s = FW_AUTH_HUMAN_SESSION.as("s");
        var hc = FW_AUTH_HUMAN_CREDENTIAL.as("hc");
        var n = FW_NODE.as("n");
        Record row =
                dsl.select(
                                g.ID,
                                g.CLIENT_ID,
                                g.HUMAN_NODE_ID,
                                g.HUMAN_SESSION_ID,
                                g.RESOURCE_URI,
                                g.SCOPES,
                                g.EXPIRES_AT)
                        .from(g)
                        .join(s)
                        .on(
                                s.ID.eq(g.HUMAN_SESSION_ID)
                                        .and(s.HUMAN_IDENTITY_NODE_ID.eq(g.HUMAN_NODE_ID)))
                        .join(hc)
                        .on(
                                hc.ID.eq(s.HUMAN_CREDENTIAL_ID)
                                        .and(
                                                hc.HUMAN_IDENTITY_NODE_ID.eq(
                                                        s.HUMAN_IDENTITY_NODE_ID)))
                        .join(n)
                        .on(n.id.eq(s.HUMAN_IDENTITY_NODE_ID))
                        .where(
                                g.ID.eq(grantId)
                                        .and(g.CLIENT_ID.eq(clientId))
                                        .and(g.RESOURCE_URI.eq(resourceUri))
                                        .and(g.STATUS.eq(OAuthGrantStatus.ACTIVE.code()))
                                        .and(g.EXPIRES_AT.gt(currentOffsetDateTime()))
                                        .and(s.STATUS.eq(HumanSessionStatus.ACTIVE.code()))
                                        .and(s.EXPIRES_AT.gt(currentOffsetDateTime()))
                                        .and(hc.STATUS.eq(HumanCredentialStatus.ACTIVE.code()))
                                        .and(hc.REVISION.eq(s.CREDENTIAL_REVISION))
                                        .and(n.status.eq(NodeStatus.ACTIVE.code()))
                                        .and(n.revision.eq(s.IDENTITY_REVISION)))
                        .fetchOne();
        if (row == null) throw unauthorized();
        OffsetDateTime expiresAt = row.get(g.EXPIRES_AT);
        long remainingSeconds = Duration.between(OffsetDateTime.now(), expiresAt).getSeconds();
        return new GrantContext(
                row.get(g.ID),
                row.get(g.CLIENT_ID),
                row.get(g.HUMAN_NODE_ID),
                row.get(g.HUMAN_SESSION_ID),
                row.get(g.RESOURCE_URI),
                row.get(g.SCOPES),
                expiresAt,
                remainingSeconds);
    }

    private static final long ACCESS_TOKEN_TTL_SECONDS = 300;

    private ResponseStatusException unauthorized() {
        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "OAuth token request is invalid");
    }

    record RefreshReplacement(UUID id, UUID familyId, String refreshToken) {}

    record GrantContext(
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            String resourceUri,
            JSONB scopes,
            OffsetDateTime grantExpiresAt,
            long remainingSeconds) {}

    record IssuedTokens(TokenResponse response, UUID refreshTokenId) {}
}
