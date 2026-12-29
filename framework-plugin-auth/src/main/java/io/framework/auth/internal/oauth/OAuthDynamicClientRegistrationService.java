package io.framework.auth.internal.oauth;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.function;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.val;

import io.framework.api.security.CorrelationContext;
import io.framework.api.security.FrameworkEndpointPolicy;
import io.framework.auth.internal.jooq.Tables;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Controlled RFC 7591 registration for Agent Host public MCP clients. */
@Service
@ConditionalOnProperty(
        prefix = "framework.auth.oauth.dynamic-registration",
        name = "enabled",
        havingValue = "true")
public class OAuthDynamicClientRegistrationService {
    private static final String DEFAULT_CLIENT_NAME = "Framework MCP Client";
    private static final String MCP_SCOPE = "mcp:tools";
    private static final String RATE_LIMIT_LOCK = "framework:oauth-dynamic-client-registration";
    private static final List<String> ALLOWED_GRANTS =
            List.of(OAuthCodes.GRANT_AUTHORIZATION_CODE, OAuthCodes.GRANT_REFRESH_TOKEN);
    private static final List<String> ALLOWED_RESPONSES = List.of(OAuthCodes.RESPONSE_CODE);

    private final DSLContext dsl;
    private final OAuthClientService clients;
    private final OAuthDynamicClientRegistrationProperties properties;
    private final Clock clock;
    private final String resourceUri;

    public OAuthDynamicClientRegistrationService(
            DSLContext dsl,
            OAuthClientService clients,
            OAuthDynamicClientRegistrationProperties properties,
            Clock clock,
            @Value("${framework.auth.oauth.resource-uri:}") String resourceUri,
            FrameworkEndpointPolicy endpointPolicy) {
        this.dsl = dsl;
        this.clients = clients;
        this.properties = properties;
        this.clock = clock;
        this.resourceUri =
                endpointPolicy.canonicalMetadataUri(resourceUri, "OAuth protected resource");
        if (this.resourceUri.isBlank())
            throw new IllegalArgumentException(
                    "OAuth protected resource is required when dynamic registration is enabled");
    }

    /**
     * Invalid requests are committed as rejected attempts so rate limiting cannot be bypassed by
     * repeatedly sending bad metadata. Unexpected persistence failures still roll back atomically.
     */
    @Transactional(noRollbackFor = OAuthDynamicClientRegistrationException.class)
    public OAuthDynamicClientRegistrationDtos.RegistrationResponse register(
            OAuthDynamicClientRegistrationDtos.RegistrationRequest request) {
        UUID attemptId = reserveAttempt();
        try {
            if (request == null) throw invalidMetadata("Registration metadata is required");
            String clientName = normalizeClientName(request.clientName());
            requireAuthMethod(request.tokenEndpointAuthMethod());
            requireExactSet(request.grantTypes(), ALLOWED_GRANTS, "grant_types");
            requireExactSet(request.responseTypes(), ALLOWED_RESPONSES, "response_types");
            requireScope(request.scope());

            try {
                clients.validateClientName(clientName);
            } catch (ResponseStatusException exception) {
                throw invalidMetadata("client_name must be 1..200 characters");
            }
            List<String> redirects;
            try {
                redirects = clients.validateRedirects(request.redirectUris());
            } catch (ResponseStatusException exception) {
                throw invalidRedirect(
                        "redirect_uris must contain exact HTTPS or loopback HTTP URIs");
            }

            OAuthClientDtos.IssuedClient issued =
                    clients.createDynamic(
                            clientName, redirects, List.of(MCP_SCOPE), List.of(resourceUri));
            completeAttempt(attemptId, issued.id());
            return new OAuthDynamicClientRegistrationDtos.RegistrationResponse(
                    issued.clientId(),
                    clock.instant().getEpochSecond(),
                    issued.redirectUris(),
                    issued.tokenEndpointAuthMethod(),
                    issued.grantTypes(),
                    issued.responseTypes(),
                    issued.clientName(),
                    MCP_SCOPE);
        } catch (OAuthDynamicClientRegistrationException exception) {
            rejectAttempt(attemptId, exception.auditReason());
            throw exception;
        }
    }

    private UUID reserveAttempt() {
        dsl.select(
                        function(
                                "pg_advisory_xact_lock",
                                Object.class,
                                function(
                                        "hashtextextended",
                                        Long.class,
                                        val(RATE_LIMIT_LOCK),
                                        inline(0L))))
                .fetchOne();
        OffsetDateTime cutoff =
                OffsetDateTime.now(clock)
                        .withOffsetSameInstant(ZoneOffset.UTC)
                        .minus(properties.getWindow());
        int attempts =
                dsl.fetchCount(
                        Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT,
                        Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.CREATED_AT.ge(cutoff));
        if (attempts >= properties.getMaxAttemptsPerWindow()) {
            throw new OAuthDynamicClientRegistrationException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    OAuthDynamicRegistrationCodes.ERROR_RATE_LIMITED,
                    "Dynamic client registration rate limit exceeded",
                    OAuthDynamicRegistrationCodes.REASON_INVALID_CLIENT_METADATA);
        }
        UUID id = UUID.randomUUID();
        dsl.insertInto(Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT)
                .columns(
                        Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.ID,
                        Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.OUTCOME,
                        Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.CORRELATION_ID)
                .values(
                        id,
                        OAuthDynamicRegistrationCodes.OUTCOME_PENDING,
                        CorrelationContext.current())
                .execute();
        return id;
    }

    private void completeAttempt(UUID attemptId, UUID clientRecordId) {
        int changed =
                dsl.update(Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT)
                        .set(
                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.OUTCOME,
                                OAuthDynamicRegistrationCodes.OUTCOME_REGISTERED)
                        .set(
                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.CLIENT_RECORD_ID,
                                clientRecordId)
                        .set(
                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.REASON_CODE,
                                OAuthClientAuditCodes.REASON_DYNAMIC_REGISTERED)
                        .set(
                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.COMPLETED_AT,
                                currentOffsetDateTime())
                        .where(
                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT
                                        .ID
                                        .eq(attemptId)
                                        .and(
                                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT
                                                        .OUTCOME.eq(
                                                        OAuthDynamicRegistrationCodes
                                                                .OUTCOME_PENDING)))
                        .execute();
        if (changed != 1)
            throw new IllegalStateException("Dynamic registration attempt completion conflict");
    }

    private void rejectAttempt(UUID attemptId, String reason) {
        int changed =
                dsl.update(Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT)
                        .set(
                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.OUTCOME,
                                OAuthDynamicRegistrationCodes.OUTCOME_REJECTED)
                        .set(Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.REASON_CODE, reason)
                        .set(
                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT.COMPLETED_AT,
                                currentOffsetDateTime())
                        .where(
                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT
                                        .ID
                                        .eq(attemptId)
                                        .and(
                                                Tables.FW_AUTH_OAUTH_DYNAMIC_REGISTRATION_ATTEMPT
                                                        .OUTCOME.eq(
                                                        OAuthDynamicRegistrationCodes
                                                                .OUTCOME_PENDING)))
                        .execute();
        if (changed != 1)
            throw new IllegalStateException("Dynamic registration attempt rejection conflict");
    }

    private String normalizeClientName(String value) {
        return value == null || value.isBlank() ? DEFAULT_CLIENT_NAME : value.trim();
    }

    private void requireAuthMethod(String value) {
        if (!OAuthCodes.AUTH_METHOD_NONE.equals(value))
            throw invalidMetadata("token_endpoint_auth_method must be none");
    }

    private void requireExactSet(List<String> actual, List<String> expected, String field) {
        if (actual == null
                || actual.size() != expected.size()
                || actual.stream().anyMatch(value -> value == null || value.isBlank())
                || actual.stream().distinct().count() != actual.size()
                || !Set.copyOf(actual).equals(Set.copyOf(expected)))
            throw invalidMetadata(field + " is not supported");
    }

    private void requireScope(String value) {
        if (value == null || value.isBlank()) return;
        List<String> scopes = List.of(value.trim().split("\\s+"));
        if (scopes.size() != 1 || !MCP_SCOPE.equals(scopes.get(0)))
            throw invalidMetadata("scope must be mcp:tools");
    }

    private OAuthDynamicClientRegistrationException invalidMetadata(String description) {
        return new OAuthDynamicClientRegistrationException(
                HttpStatus.BAD_REQUEST,
                OAuthDynamicRegistrationCodes.ERROR_INVALID_CLIENT_METADATA,
                description,
                OAuthDynamicRegistrationCodes.REASON_INVALID_CLIENT_METADATA);
    }

    private OAuthDynamicClientRegistrationException invalidRedirect(String description) {
        return new OAuthDynamicClientRegistrationException(
                HttpStatus.BAD_REQUEST,
                OAuthDynamicRegistrationCodes.ERROR_INVALID_REDIRECT_URI,
                description,
                OAuthDynamicRegistrationCodes.REASON_INVALID_REDIRECT_URI);
    }
}
