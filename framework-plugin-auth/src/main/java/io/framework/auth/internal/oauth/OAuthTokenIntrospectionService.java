package io.framework.auth.internal.oauth;

import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_CREDENTIAL;
import static io.framework.auth.internal.jooq.Tables.FW_AUTH_HUMAN_SESSION;
import static io.framework.auth.internal.persistence.IdentityStateTable.FW_NODE;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.auth.internal.human.HumanCredentialStatus;
import io.framework.auth.internal.human.HumanSessionStatus;
import io.framework.auth.internal.jooq.Tables;
import io.framework.auth.internal.oauth.OAuthTokenService.TokenIntrospection;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates OAuth token, grant, client and HUMAN session snapshots for introspection and
 * delegation.
 */
@Service
public class OAuthTokenIntrospectionService {

    private final DSLContext dsl;

    private final OAuthTokenCodec codec;

    public OAuthTokenIntrospectionService(DSLContext dsl, ObjectMapper mapper) {
        this.dsl = dsl;
        this.codec = new OAuthTokenCodec(mapper);
    }

    @Transactional(readOnly = true)
    public TokenIntrospection introspect(String accessToken, String expectedResource) {
        if (accessToken == null
                || accessToken.isBlank()
                || expectedResource == null
                || expectedResource.isBlank()) return TokenIntrospection.inactive();
        return introspectByHash(codec.hash(accessToken), expectedResource);
    }

    @Transactional
    public boolean isActiveDelegationSource(
            UUID accessTokenId,
            UUID grantId,
            String clientId,
            UUID humanNodeId,
            UUID humanSessionId,
            String resourceUri) {
        if (accessTokenId == null
                || grantId == null
                || clientId == null
                || humanNodeId == null
                || humanSessionId == null
                || resourceUri == null) return false;
        Record lockedSession =
                dsl.select(FW_AUTH_HUMAN_SESSION.ID)
                        .from(FW_AUTH_HUMAN_SESSION)
                        .where(
                                FW_AUTH_HUMAN_SESSION
                                        .ID
                                        .eq(humanSessionId)
                                        .and(
                                                FW_AUTH_HUMAN_SESSION.HUMAN_IDENTITY_NODE_ID.eq(
                                                        humanNodeId)))
                        .forUpdate()
                        .fetchOne();
        if (lockedSession == null) return false;
        var token = Tables.FW_AUTH_OAUTH_ACCESS_TOKEN;
        Record source =
                dsl.select(token.TOKEN_HASH)
                        .from(token)
                        .where(
                                token.ID
                                        .eq(accessTokenId)
                                        .and(token.GRANT_ID.eq(grantId))
                                        .and(token.CLIENT_ID.eq(clientId))
                                        .and(token.HUMAN_NODE_ID.eq(humanNodeId))
                                        .and(token.HUMAN_SESSION_ID.eq(humanSessionId)))
                        .forUpdate()
                        .fetchOne();
        if (source == null) return false;
        TokenIntrospection state = introspectByHash(source.get(token.TOKEN_HASH), resourceUri);
        return state.active()
                && accessTokenId.toString().equals(state.accessTokenId())
                && grantId.toString().equals(state.grantId())
                && clientId.equals(state.clientId())
                && humanNodeId.toString().equals(state.subject())
                && humanSessionId.toString().equals(state.sessionId())
                && state.scope() != null
                && List.of(state.scope().split("\\s+")).contains("mcp:tools");
    }

    private TokenIntrospection introspectByHash(String tokenHash, String expectedResource) {
        var t = Tables.FW_AUTH_OAUTH_ACCESS_TOKEN.as("t");
        var g = Tables.FW_AUTH_OAUTH_GRANT.as("g");
        var c = Tables.FW_AUTH_OAUTH_CLIENT.as("c");
        var s = FW_AUTH_HUMAN_SESSION.as("s");
        var hc = FW_AUTH_HUMAN_CREDENTIAL.as("hc");
        var n = FW_NODE.as("n");
        Record row =
                dsl.select(
                                t.ID,
                                t.GRANT_ID,
                                t.CLIENT_ID,
                                t.HUMAN_NODE_ID,
                                t.HUMAN_SESSION_ID,
                                t.RESOURCE_URI,
                                t.SCOPES,
                                t.EXPIRES_AT,
                                t.REVOKED_AT,
                                g.STATUS,
                                g.EXPIRES_AT,
                                c.STATUS,
                                s.STATUS,
                                s.EXPIRES_AT,
                                hc.STATUS,
                                hc.REVISION,
                                n.status,
                                n.revision,
                                s.CREDENTIAL_REVISION,
                                s.IDENTITY_REVISION)
                        .from(t)
                        .join(g)
                        .on(g.ID.eq(t.GRANT_ID))
                        .join(c)
                        .on(c.CLIENT_ID.eq(t.CLIENT_ID))
                        .join(s)
                        .on(
                                s.ID.eq(t.HUMAN_SESSION_ID)
                                        .and(s.HUMAN_IDENTITY_NODE_ID.eq(t.HUMAN_NODE_ID)))
                        .join(hc)
                        .on(
                                hc.ID.eq(s.HUMAN_CREDENTIAL_ID)
                                        .and(
                                                hc.HUMAN_IDENTITY_NODE_ID.eq(
                                                        s.HUMAN_IDENTITY_NODE_ID)))
                        .join(n)
                        .on(n.id.eq(s.HUMAN_IDENTITY_NODE_ID))
                        .where(t.TOKEN_HASH.eq(tokenHash))
                        .fetchOne();
        if (row == null) return TokenIntrospection.inactive();
        OffsetDateTime now = OffsetDateTime.now();
        boolean active =
                row.get(t.REVOKED_AT) == null
                        && row.get(t.EXPIRES_AT).isAfter(now)
                        && OAuthGrantStatus.ACTIVE.matches(row.get(g.STATUS))
                        && row.get(g.EXPIRES_AT).isAfter(now)
                        && OAuthClientStatus.ACTIVE.matches(row.get(c.STATUS))
                        && HumanSessionStatus.ACTIVE.matches(row.get(s.STATUS))
                        && row.get(s.EXPIRES_AT).isAfter(now)
                        && HumanCredentialStatus.ACTIVE.matches(row.get(hc.STATUS))
                        && NodeStatus.ACTIVE.code().equals(row.get(n.status))
                        && row.get(s.CREDENTIAL_REVISION).longValue()
                                == row.get(hc.REVISION).longValue()
                        && row.get(s.IDENTITY_REVISION).longValue()
                                == row.get(n.revision).longValue()
                        && expectedResource.equals(row.get(t.RESOURCE_URI));
        if (!active) return TokenIntrospection.inactive();
        List<String> scopes = codec.readScopes(row.get(t.SCOPES));
        return new TokenIntrospection(
                true,
                row.get(t.ID).toString(),
                row.get(t.GRANT_ID).toString(),
                row.get(t.CLIENT_ID),
                row.get(t.HUMAN_NODE_ID).toString(),
                row.get(t.HUMAN_SESSION_ID).toString(),
                row.get(t.RESOURCE_URI),
                String.join(" ", scopes),
                row.get(t.EXPIRES_AT).toEpochSecond());
    }
}
