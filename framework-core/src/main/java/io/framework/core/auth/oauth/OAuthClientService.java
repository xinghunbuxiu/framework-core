package io.framework.core.auth.oauth;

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

@Service
public class OAuthClientService {
    private static final Set<String> SUPPORTED_GRANTS = Set.of("authorization_code", "refresh_token");
    private static final Set<String> SUPPORTED_RESPONSES = Set.of("code");
    private final DSLContext dsl;
    private final ObjectMapper mapper;
    private final SecureRandom random = new SecureRandom();

    public OAuthClientService(DSLContext dsl, ObjectMapper mapper) {
        this.dsl = dsl;
        this.mapper = mapper;
    }

    @Transactional
    public OAuthClientDtos.IssuedClient create(OAuthClientDtos.CreateRequest request, UUID creatorHumanNodeId) {
        if (request == null || creatorHumanNodeId == null || request.clientName() == null
            || request.clientName().isBlank() || request.clientName().length() > 200) {
            throw badRequest("Client name and creator are required");
        }
        String type = request.clientType() == null ? "" : request.clientType().trim().toUpperCase(Locale.ROOT);
        if (!Set.of("PUBLIC", "CONFIDENTIAL").contains(type))
            throw badRequest("clientType must be PUBLIC or CONFIDENTIAL");
        List<String> redirects = validateRedirects(request.redirectUris());
        List<String> scopes = validateValues(request.allowedScopes(), "scope");
        List<String> resources = validateResources(request.allowedResources());
        String clientId = "fwo_" + randomToken(24);
        String secret = "CONFIDENTIAL".equals(type) ? "fws_oauth_" + randomToken(32) : null;
        UUID id = UUID.randomUUID();
        String method = "CONFIDENTIAL".equals(type) ? "client_secret_basic" : "none";
        dsl.execute("""
            INSERT INTO fw_auth_oauth_client
              (id,client_id,client_secret_hash,client_name,client_type,token_endpoint_auth_method,
               redirect_uris,grant_types,response_types,allowed_scopes,allowed_resources,
               status,created_by_human_node_id)
            VALUES (?,?,?, ?,?,?,?::jsonb,?::jsonb,?::jsonb,?::jsonb,?::jsonb,'ACTIVE',?)
            """, id, clientId, secret == null ? null : hash(secret), request.clientName().trim(),
            type, method, json(redirects), json(List.copyOf(SUPPORTED_GRANTS)),
            json(List.copyOf(SUPPORTED_RESPONSES)), json(scopes), json(resources), creatorHumanNodeId);
        return new OAuthClientDtos.IssuedClient(id, clientId, secret, request.clientName().trim(),
            type, method, redirects, List.copyOf(SUPPORTED_GRANTS), List.copyOf(SUPPORTED_RESPONSES),
            scopes, resources, "ACTIVE", 1);
    }

    @Transactional
    public OAuthClientDtos.IssuedClient rotateSecret(UUID id, long expectedRevision) {
        Record row = findForUpdate(id);
        if (!"CONFIDENTIAL".equals(row.get("client_type", String.class)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "PUBLIC clients do not have a Client Secret");
        if (!"ACTIVE".equals(row.get("status", String.class))
            || row.get("revision", Long.class) != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth client state or revision conflict");
        String secret = "fws_oauth_" + randomToken(32);
        int changed = dsl.execute("""
            UPDATE fw_auth_oauth_client
            SET client_secret_hash=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND status='ACTIVE' AND revision=?
            """, hash(secret), id, expectedRevision);
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth client revision conflict");
        OAuthClientDtos.ClientView view = get(id);
        return new OAuthClientDtos.IssuedClient(view.id(), view.clientId(), secret, view.clientName(),
            view.clientType(), view.tokenEndpointAuthMethod(), view.redirectUris(), view.grantTypes(),
            view.responseTypes(), view.allowedScopes(), view.allowedResources(), view.status(), view.revision());
    }

    @Transactional
    public OAuthClientDtos.ClientView revoke(UUID id, long expectedRevision) {
        int changed = dsl.execute("""
            UPDATE fw_auth_oauth_client
            SET status='REVOKED',revoked_at=CURRENT_TIMESTAMP,revision=revision+1,
                updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND status IN ('ACTIVE','SUSPENDED') AND revision=?
            """, id, expectedRevision);
        if (changed != 1) {
            if (dsl.fetchExists(dsl.selectOne().from("fw_auth_oauth_client")
                .where(org.jooq.impl.DSL.field("id").eq(id))))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "OAuth client state or revision conflict");
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "OAuth client not found");
        }
        return get(id);
    }

    @Transactional(readOnly = true)
    public OAuthClientDtos.ClientView findActiveByClientId(String clientId) {
        Record row = findByClientId(clientId);
        if (row == null || !"ACTIVE".equals(row.get("status", String.class)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "OAuth client is invalid or inactive");
        return view(row);
    }

    @Transactional(readOnly = true)
    public OAuthClientDtos.ClientView authenticateTokenEndpointClient(String clientId, String clientSecret) {
        Record row = findByClientId(clientId);
        if (row == null || !"ACTIVE".equals(row.get("status", String.class)))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "OAuth client authentication failed");

        String type = row.get("client_type", String.class);
        String storedHash = row.get("client_secret_hash", String.class);
        if ("PUBLIC".equals(type)) {
            if (clientSecret != null && !clientSecret.isBlank())
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Public OAuth clients do not authenticate with a secret");
        } else if ("CONFIDENTIAL".equals(type)) {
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
        return dsl.fetchOne("""
            SELECT id,client_id,client_secret_hash,client_name,client_type,token_endpoint_auth_method,
                   redirect_uris,grant_types,response_types,allowed_scopes,allowed_resources,
                   status,revision,created_by_human_node_id,created_at,updated_at
            FROM fw_auth_oauth_client WHERE client_id=?
            """, clientId);
    }

    @Transactional(readOnly = true)
    public List<OAuthClientDtos.ClientView> list() {
        return dsl.fetch("""
            SELECT id,client_id,client_name,client_type,token_endpoint_auth_method,
                   redirect_uris,grant_types,response_types,allowed_scopes,allowed_resources,
                   status,revision,created_by_human_node_id,created_at,updated_at
            FROM fw_auth_oauth_client ORDER BY created_at DESC,id
            """).map(this::view);
    }

    @Transactional(readOnly = true)
    public OAuthClientDtos.ClientView get(UUID id) {
        Record row = dsl.fetchOne("""
            SELECT id,client_id,client_name,client_type,token_endpoint_auth_method,
                   redirect_uris,grant_types,response_types,allowed_scopes,allowed_resources,
                   status,revision,created_by_human_node_id,created_at,updated_at
            FROM fw_auth_oauth_client WHERE id=?
            """, id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "OAuth client not found");
        return view(row);
    }

    private Record findForUpdate(UUID id) {
        Record row = dsl.fetchOne("SELECT id,client_type,status,revision FROM fw_auth_oauth_client WHERE id=? FOR UPDATE", id);
        if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "OAuth client not found");
        return row;
    }

    private OAuthClientDtos.ClientView view(Record row) {
        return new OAuthClientDtos.ClientView(row.get("id", UUID.class), row.get("client_id", String.class),
            row.get("client_name", String.class), row.get("client_type", String.class),
            row.get("token_endpoint_auth_method", String.class), values(row, "redirect_uris"),
            values(row, "grant_types"), values(row, "response_types"), values(row, "allowed_scopes"),
            values(row, "allowed_resources"), row.get("status", String.class),
            row.get("revision", Long.class), row.get("created_by_human_node_id", UUID.class),
            row.get("created_at", java.time.OffsetDateTime.class),
            row.get("updated_at", java.time.OffsetDateTime.class));
    }

    private List<String> values(Record row, String column) {
        try {
            JSONB value = row.get(column, JSONB.class);
            return mapper.readValue(value.data(), new TypeReference<List<String>>() {});
        } catch (Exception exception) {
            throw new IllegalStateException("Stored OAuth client JSON is invalid: " + column, exception);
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
                || !("https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme()) && local))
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
                    || uri.getFragment() != null || !("https".equalsIgnoreCase(uri.getScheme())
                    || ("http".equalsIgnoreCase(uri.getScheme()) && local)))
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
