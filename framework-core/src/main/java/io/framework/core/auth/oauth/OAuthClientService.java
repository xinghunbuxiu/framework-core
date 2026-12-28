package io.framework.core.auth.oauth;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.auth.authorization.PlatformAdministratorGuard;
import io.framework.core.jooq.Tables;
import io.framework.core.observability.context.CorrelationContext;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import static org.jooq.impl.DSL.currentOffsetDateTime;

@Service
public class OAuthClientService {
    private static final Set<String> SUPPORTED_GRANTS = Set.of(
        OAuthCodes.GRANT_AUTHORIZATION_CODE, OAuthCodes.GRANT_REFRESH_TOKEN);
    private static final Set<String> SUPPORTED_RESPONSES = Set.of(OAuthCodes.RESPONSE_CODE);
    private final DSLContext dsl;
    private final ObjectMapper mapper;
    private final PlatformAdministratorGuard administrators;
    private final OAuthClientAuditRepository audit;
    private final SecureRandom random = new SecureRandom();

    public OAuthClientService(DSLContext dsl, ObjectMapper mapper,
                              PlatformAdministratorGuard administrators,
                              OAuthClientAuditRepository audit) {
        this.dsl = dsl;
        this.mapper = mapper;
        this.administrators = administrators;
        this.audit = audit;
    }

    @Transactional
    public OAuthClientDtos.IssuedClient create(AuthenticatedContext actorContext,
                                               OAuthClientDtos.CreateRequest request) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        if (request == null || request.clientName() == null
            || request.clientName().isBlank() || request.clientName().length() > 200) {
            throw badRequest("Client name is required");
        }
        String type = request.clientType() == null ? "" : request.clientType().trim().toUpperCase(Locale.ROOT);
        if (!OAuthClientType.PUBLIC.matches(type) && !OAuthClientType.CONFIDENTIAL.matches(type))
            throw badRequest("clientType must be PUBLIC or CONFIDENTIAL");
        List<String> redirects = validateRedirects(request.redirectUris());
        List<String> scopes = validateValues(request.allowedScopes(), "scope");
        List<String> resources = validateResources(request.allowedResources());
        String clientId = "fwo_" + randomToken(24);
        String secret = OAuthClientType.CONFIDENTIAL.matches(type) ? "fws_oauth_" + randomToken(32) : null;
        UUID id = UUID.randomUUID();
        String method = OAuthClientType.CONFIDENTIAL.matches(type)
            ? OAuthCodes.AUTH_METHOD_CLIENT_SECRET_BASIC
            : OAuthCodes.AUTH_METHOD_NONE;
        dsl.insertInto(Tables.FW_AUTH_OAUTH_CLIENT)
            .columns(
                Tables.FW_AUTH_OAUTH_CLIENT.ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_SECRET_HASH, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_NAME, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_TYPE,
                Tables.FW_AUTH_OAUTH_CLIENT.TOKEN_ENDPOINT_AUTH_METHOD, Tables.FW_AUTH_OAUTH_CLIENT.REDIRECT_URIS, Tables.FW_AUTH_OAUTH_CLIENT.GRANT_TYPES,
                Tables.FW_AUTH_OAUTH_CLIENT.RESPONSE_TYPES, Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_SCOPES, Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_RESOURCES,
                Tables.FW_AUTH_OAUTH_CLIENT.STATUS, Tables.FW_AUTH_OAUTH_CLIENT.CREATED_BY_HUMAN_NODE_ID)
            .values(
                id, clientId, secret == null ? null : hash(secret), request.clientName().trim(),
                type, method,
                JSONB.valueOf(json(redirects)),
                JSONB.valueOf(json(List.copyOf(SUPPORTED_GRANTS))),
                JSONB.valueOf(json(List.copyOf(SUPPORTED_RESPONSES))),
                JSONB.valueOf(json(scopes)),
                JSONB.valueOf(json(resources)),
                OAuthClientStatus.ACTIVE.code(),
                actorNodeId)
            .execute();
        audit.append(new OAuthClientAuditRepository.Event(
            id, clientId, actorNodeId, "CREATE", null, "ACTIVE", null, 1L,
            "ADMIN_CREATED", CorrelationContext.current()));
        return new OAuthClientDtos.IssuedClient(id, clientId, secret, request.clientName().trim(),
            type, method, redirects, List.copyOf(SUPPORTED_GRANTS), List.copyOf(SUPPORTED_RESPONSES),
            scopes, resources, OAuthClientStatus.ACTIVE.code(), 1);
    }

    @Transactional
    public OAuthClientDtos.IssuedClient rotateSecret(AuthenticatedContext actorContext,
                                                      UUID id, long expectedRevision) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        Record row = findForUpdate(id);
        if (!OAuthClientType.CONFIDENTIAL.matches(row.get(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_TYPE)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PUBLIC clients do not have a Client Secret");
        if (!OAuthClientStatus.ACTIVE.matches(row.get(Tables.FW_AUTH_OAUTH_CLIENT.STATUS))
            || row.get(Tables.FW_AUTH_OAUTH_CLIENT.REVISION) != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth client state or revision conflict");
        String secret = "fws_oauth_" + randomToken(32);
        int changed = dsl.update(Tables.FW_AUTH_OAUTH_CLIENT)
            .set(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_SECRET_HASH, hash(secret))
            .set(Tables.FW_AUTH_OAUTH_CLIENT.REVISION, Tables.FW_AUTH_OAUTH_CLIENT.REVISION.plus(1))
            .set(Tables.FW_AUTH_OAUTH_CLIENT.UPDATED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_CLIENT.ID.eq(id)
                .and(Tables.FW_AUTH_OAUTH_CLIENT.STATUS.eq(OAuthClientStatus.ACTIVE.code()))
                .and(Tables.FW_AUTH_OAUTH_CLIENT.REVISION.eq(expectedRevision)))
            .execute();
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth client revision conflict");
        audit.append(new OAuthClientAuditRepository.Event(
            id, row.get(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID), actorNodeId,
            "ROTATE_SECRET", "ACTIVE", "ACTIVE", expectedRevision, expectedRevision + 1,
            "ADMIN_ROTATED_SECRET", CorrelationContext.current()));
        OAuthClientDtos.ClientView view = get(id);
        return new OAuthClientDtos.IssuedClient(view.id(), view.clientId(), secret, view.clientName(),
            view.clientType(), view.tokenEndpointAuthMethod(), view.redirectUris(), view.grantTypes(),
            view.responseTypes(), view.allowedScopes(), view.allowedResources(), view.status(), view.revision());
    }

    @Transactional
    public OAuthClientDtos.ClientView revoke(AuthenticatedContext actorContext,
                                             UUID id, long expectedRevision) {
        UUID actorNodeId = administrators.requireHumanAdministrator(actorContext);
        Record current = findForUpdate(id);
        String beforeStatus = current.get(Tables.FW_AUTH_OAUTH_CLIENT.STATUS);
        if ((!OAuthClientStatus.ACTIVE.matches(beforeStatus)
                && !OAuthClientStatus.SUSPENDED.matches(beforeStatus))
            || current.get(Tables.FW_AUTH_OAUTH_CLIENT.REVISION) != expectedRevision) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth client state or revision conflict");
        }
        int changed = dsl.update(Tables.FW_AUTH_OAUTH_CLIENT)
            .set(Tables.FW_AUTH_OAUTH_CLIENT.STATUS, OAuthClientStatus.REVOKED.code())
            .set(Tables.FW_AUTH_OAUTH_CLIENT.REVOKED_AT, currentOffsetDateTime())
            .set(Tables.FW_AUTH_OAUTH_CLIENT.REVISION, Tables.FW_AUTH_OAUTH_CLIENT.REVISION.plus(1))
            .set(Tables.FW_AUTH_OAUTH_CLIENT.UPDATED_AT, currentOffsetDateTime())
            .where(Tables.FW_AUTH_OAUTH_CLIENT.ID.eq(id)
                .and(Tables.FW_AUTH_OAUTH_CLIENT.STATUS.in(OAuthClientStatus.ACTIVE.code(), OAuthClientStatus.SUSPENDED.code()))
                .and(Tables.FW_AUTH_OAUTH_CLIENT.REVISION.eq(expectedRevision)))
            .execute();
        if (changed != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth client state or revision conflict");
        audit.append(new OAuthClientAuditRepository.Event(
            id, current.get(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID), actorNodeId,
            "REVOKE", beforeStatus, "REVOKED", expectedRevision, expectedRevision + 1,
            "ADMIN_REVOKED", CorrelationContext.current()));
        return get(id);
    }

    @Transactional(readOnly = true)
    public OAuthClientDtos.ClientView findActiveByClientId(String clientId) {
        Record row = findByClientId(clientId);
        if (row == null || !OAuthClientStatus.ACTIVE.matches(row.get(Tables.FW_AUTH_OAUTH_CLIENT.STATUS)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "OAuth client is invalid or inactive");
        return view(row);
    }

    @Transactional(readOnly = true)
    public OAuthClientDtos.ClientView authenticateTokenEndpointClient(String clientId, String clientSecret) {
        Record row = findByClientId(clientId);
        if (row == null || !OAuthClientStatus.ACTIVE.matches(row.get(Tables.FW_AUTH_OAUTH_CLIENT.STATUS)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "OAuth client authentication failed");

        String type = row.get(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_TYPE);
        String storedHash = row.get(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_SECRET_HASH);
        if (OAuthClientType.PUBLIC.matches(type)) {
            if (clientSecret != null && !clientSecret.isBlank())
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Public OAuth clients do not authenticate with a secret");
        } else if (OAuthClientType.CONFIDENTIAL.matches(type)) {
            if (clientSecret == null || clientSecret.isBlank() || storedHash == null
                || !MessageDigest.isEqual(
                    storedHash.getBytes(StandardCharsets.US_ASCII),
                    hash(clientSecret).getBytes(StandardCharsets.US_ASCII))) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "OAuth client authentication failed");
            }
        } else {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "OAuth client authentication failed");
        }
        return view(row);
    }

    private Record findByClientId(String clientId) {
        if (clientId == null || clientId.isBlank()) return null;
        return dsl.select(
                Tables.FW_AUTH_OAUTH_CLIENT.ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_SECRET_HASH, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_NAME, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_TYPE,
                Tables.FW_AUTH_OAUTH_CLIENT.TOKEN_ENDPOINT_AUTH_METHOD, Tables.FW_AUTH_OAUTH_CLIENT.REDIRECT_URIS, Tables.FW_AUTH_OAUTH_CLIENT.GRANT_TYPES,
                Tables.FW_AUTH_OAUTH_CLIENT.RESPONSE_TYPES, Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_SCOPES, Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_RESOURCES,
                Tables.FW_AUTH_OAUTH_CLIENT.STATUS, Tables.FW_AUTH_OAUTH_CLIENT.REVISION, Tables.FW_AUTH_OAUTH_CLIENT.CREATED_BY_HUMAN_NODE_ID,
                Tables.FW_AUTH_OAUTH_CLIENT.CREATED_AT, Tables.FW_AUTH_OAUTH_CLIENT.UPDATED_AT)
            .from(Tables.FW_AUTH_OAUTH_CLIENT)
            .where(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID.eq(clientId))
            .fetchOne();
    }

    @Transactional(readOnly = true)
    public List<OAuthClientDtos.ClientView> list(AuthenticatedContext actorContext) {
        administrators.requireHumanAdministrator(actorContext);
        return dsl.select(
                Tables.FW_AUTH_OAUTH_CLIENT.ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_NAME, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_TYPE, Tables.FW_AUTH_OAUTH_CLIENT.TOKEN_ENDPOINT_AUTH_METHOD,
                Tables.FW_AUTH_OAUTH_CLIENT.REDIRECT_URIS, Tables.FW_AUTH_OAUTH_CLIENT.GRANT_TYPES, Tables.FW_AUTH_OAUTH_CLIENT.RESPONSE_TYPES,
                Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_SCOPES, Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_RESOURCES, Tables.FW_AUTH_OAUTH_CLIENT.STATUS, Tables.FW_AUTH_OAUTH_CLIENT.REVISION,
                Tables.FW_AUTH_OAUTH_CLIENT.CREATED_BY_HUMAN_NODE_ID, Tables.FW_AUTH_OAUTH_CLIENT.CREATED_AT, Tables.FW_AUTH_OAUTH_CLIENT.UPDATED_AT)
            .from(Tables.FW_AUTH_OAUTH_CLIENT)
            .orderBy(Tables.FW_AUTH_OAUTH_CLIENT.CREATED_AT.desc(), Tables.FW_AUTH_OAUTH_CLIENT.ID)
            .fetch()
            .map(this::view);
    }

    @Transactional(readOnly = true)
    public OAuthClientDtos.ClientView get(UUID id) {
        Record row = dsl.select(
                Tables.FW_AUTH_OAUTH_CLIENT.ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_NAME, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_TYPE, Tables.FW_AUTH_OAUTH_CLIENT.TOKEN_ENDPOINT_AUTH_METHOD,
                Tables.FW_AUTH_OAUTH_CLIENT.REDIRECT_URIS, Tables.FW_AUTH_OAUTH_CLIENT.GRANT_TYPES, Tables.FW_AUTH_OAUTH_CLIENT.RESPONSE_TYPES,
                Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_SCOPES, Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_RESOURCES, Tables.FW_AUTH_OAUTH_CLIENT.STATUS, Tables.FW_AUTH_OAUTH_CLIENT.REVISION,
                Tables.FW_AUTH_OAUTH_CLIENT.CREATED_BY_HUMAN_NODE_ID, Tables.FW_AUTH_OAUTH_CLIENT.CREATED_AT, Tables.FW_AUTH_OAUTH_CLIENT.UPDATED_AT)
            .from(Tables.FW_AUTH_OAUTH_CLIENT)
            .where(Tables.FW_AUTH_OAUTH_CLIENT.ID.eq(id))
            .fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "OAuth client not found");
        return view(row);
    }

    private Record findForUpdate(UUID id) {
        Record row = dsl.select(Tables.FW_AUTH_OAUTH_CLIENT.ID, Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID,
                Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_TYPE, Tables.FW_AUTH_OAUTH_CLIENT.STATUS,
                Tables.FW_AUTH_OAUTH_CLIENT.REVISION)
            .from(Tables.FW_AUTH_OAUTH_CLIENT)
            .where(Tables.FW_AUTH_OAUTH_CLIENT.ID.eq(id))
            .forUpdate()
            .fetchOne();
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "OAuth client not found");
        return row;
    }

    private OAuthClientDtos.ClientView view(Record row) {
        return new OAuthClientDtos.ClientView(row.get(Tables.FW_AUTH_OAUTH_CLIENT.ID), row.get(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_ID),
            row.get(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_NAME), row.get(Tables.FW_AUTH_OAUTH_CLIENT.CLIENT_TYPE),
            row.get(Tables.FW_AUTH_OAUTH_CLIENT.TOKEN_ENDPOINT_AUTH_METHOD), values(row, Tables.FW_AUTH_OAUTH_CLIENT.REDIRECT_URIS),
            values(row, Tables.FW_AUTH_OAUTH_CLIENT.GRANT_TYPES), values(row, Tables.FW_AUTH_OAUTH_CLIENT.RESPONSE_TYPES),
            values(row, Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_SCOPES), values(row, Tables.FW_AUTH_OAUTH_CLIENT.ALLOWED_RESOURCES),
            row.get(Tables.FW_AUTH_OAUTH_CLIENT.STATUS), row.get(Tables.FW_AUTH_OAUTH_CLIENT.REVISION),
            row.get(Tables.FW_AUTH_OAUTH_CLIENT.CREATED_BY_HUMAN_NODE_ID),
            row.get(Tables.FW_AUTH_OAUTH_CLIENT.CREATED_AT), row.get(Tables.FW_AUTH_OAUTH_CLIENT.UPDATED_AT));
    }

    private List<String> values(Record row, org.jooq.Field<JSONB> column) {
        try {
            JSONB value = row.get(column);
            return mapper.readValue(value.data(), new TypeReference<List<String>>() {});
        } catch (Exception exception) {
            throw new IllegalStateException("Stored OAuth client JSON is invalid: " + column.getName(), exception);
        }
    }

    private List<String> validateRedirects(List<String> values) {
        List<String> result = validateValues(values, "redirect URI");
        for (String value : result) {
            URI uri;
            try { uri = URI.create(value); }
            catch (IllegalArgumentException exception) { throw badRequest("Invalid redirect URI"); }
            boolean local = uri.getHost() != null && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost());
            if (!uri.isAbsolute() || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getFragment() != null || uri.getQuery() != null
                || !(OAuthCodes.URI_SCHEME_HTTPS.equalsIgnoreCase(uri.getScheme())
                    || (OAuthCodes.URI_SCHEME_HTTP.equalsIgnoreCase(uri.getScheme()) && local))
                || value.contains("*")) {
                throw badRequest("Redirect URIs must be exact HTTPS URIs; HTTP is allowed only for loopback development");
            }
        }
        return result;
    }

    private List<String> validateResources(List<String> values) {
        List<String> result = validateValues(values, "resource URI");
        for (String value : result) {
            try {
                URI uri = URI.create(value);
                boolean local = uri.getHost() != null && Set.of("localhost", "127.0.0.1", "[::1]").contains(uri.getHost());
                if (!uri.isAbsolute() || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getFragment() != null
                    || !(OAuthCodes.URI_SCHEME_HTTPS.equalsIgnoreCase(uri.getScheme())
                    || (OAuthCodes.URI_SCHEME_HTTP.equalsIgnoreCase(uri.getScheme()) && local)))
                    throw badRequest("Resource identifiers must be absolute HTTPS URIs");
            } catch (IllegalArgumentException exception) {
                throw badRequest("Invalid resource URI");
            }
        }
        return result;
    }

    private List<String> validateValues(List<String> values, String label) {
        if (values == null || values.isEmpty() || values.size() > 50)
            throw badRequest("At least one and no more than 50 " + label + " values are required");
        List<String> result = values.stream().map(value -> value == null ? "" : value.trim()).toList();
        if (result.stream().anyMatch(value -> value.isBlank() || value.length() > 512)
            || result.stream().distinct().count() != result.size())
            throw badRequest("Invalid or duplicate " + label + " values");
        return result;
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception exception) { throw new IllegalStateException("Cannot serialize OAuth client metadata", exception); }
    }

    private String randomToken(int bytes) {
        byte[] value = new byte[bytes];
        random.nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) { throw new IllegalStateException("SHA-256 is unavailable", exception); }
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
