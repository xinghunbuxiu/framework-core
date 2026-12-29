package io.framework.mcp.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.mcp.gate.ActionCatalog;
import io.framework.mcp.gate.GateClient;
import io.framework.mcp.gate.OAuthTokenIntrospection;
import io.modelcontextprotocol.server.transport.HeaderAccessor;
import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import io.modelcontextprotocol.server.transport.ServerTransportSecurityException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.filter.OncePerRequestFilter;

public class McpServiceTokenFilter extends OncePerRequestFilter {

    private static final String MCP_PATH = "/mcp";

    private static final String ROOT_PATH = "/";

    private static final String HTTP_OPTIONS = "OPTIONS";

    public static final String CATALOG_ATTRIBUTE = "framework.mcp.actionCatalog";

    public static final String SERVICE_AUTHORIZATION_ATTRIBUTE =
            "framework.mcp.serviceAuthorization";

    public static final String OAUTH_ACCESS_TOKEN_ATTRIBUTE = "framework.mcp.oauthAccessToken";

    public static final String OAUTH_CONTEXT_ATTRIBUTE = "framework.mcp.oauthContext";

    public static final String CORRELATION_ATTRIBUTE = "framework.mcp.correlationId";

    private static final Logger LOGGER = LoggerFactory.getLogger(McpServiceTokenFilter.class);

    private final GateClient gate;

    private final FrameworkServiceTokenProvider serviceTokens;

    private final ServerHttpHeaderValidator headerValidator;

    private final ObjectMapper mapper;

    private final String resourceUri;

    public McpServiceTokenFilter(
            GateClient gate,
            FrameworkServiceTokenProvider serviceTokens,
            ServerHttpHeaderValidator headerValidator,
            ObjectMapper mapper,
            @Value("${framework.mcp.resource-uri:}") String resourceUri) {
        if (resourceUri == null || resourceUri.isBlank())
            throw new IllegalStateException("FRAMEWORK_MCP_RESOURCE_URI is required");
        this.gate = gate;
        this.serviceTokens = serviceTokens;
        this.headerValidator = headerValidator;
        this.mapper = mapper;
        this.resourceUri = resourceUri;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !MCP_PATH.equals(request.getServletPath())
                || HTTP_OPTIONS.equalsIgnoreCase(request.getMethod());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            headerValidator.validate(new ServletHeaderAccessor(request));
        } catch (ServerTransportSecurityException exception) {
            LOGGER.warn(
                    "mcp_auth outcome=REJECTED reason=ORIGIN_OR_HOST_DENIED status={}",
                    exception.getStatusCode());
            writeError(response, exception.getStatusCode(), "MCP origin or host is not allowed");
            return;
        }
        String authorization = request.getHeader("Authorization");
        if (authorization == null
                || !authorization.startsWith("Bearer ")
                || authorization.substring(7).isBlank()) {
            response.setHeader(
                    "WWW-Authenticate",
                    "Bearer resource_metadata=\"" + resourceMetadataUri() + "\"");
            LOGGER.warn(
                    "mcp_auth outcome=REJECTED reason=MISSING_OAUTH_TOKEN resource={}",
                    resourceUri);
            writeError(
                    response, HttpStatus.UNAUTHORIZED.value(), "An OAuth access token is required");
            return;
        }
        String oauthAccessToken = authorization.substring(7);
        final UUID correlationId;
        try {
            String requested = request.getHeader("X-Correlation-ID");
            correlationId = requested == null ? UUID.randomUUID() : UUID.fromString(requested);
        } catch (IllegalArgumentException exception) {
            writeError(response, HttpStatus.BAD_REQUEST.value(), "X-Correlation-ID must be a UUID");
            return;
        }
        try {
            String serviceAuthorization = serviceTokens.authorization();
            ActionCatalog catalog = gate.catalog(serviceAuthorization);
            OAuthTokenIntrospection oauth =
                    gate.introspect(oauthAccessToken, resourceUri, serviceAuthorization);
            if (!oauth.active() || !resourceUri.equals(oauth.resource())) {
                response.setHeader(
                        "WWW-Authenticate",
                        "Bearer resource_metadata=\""
                                + resourceMetadataUri()
                                + "\", error=\"invalid_token\"");
                LOGGER.warn(
                        "mcp_auth outcome=REJECTED reason=INVALID_TOKEN correlationId={} resource={}",
                        correlationId,
                        resourceUri);
                writeError(
                        response,
                        HttpStatus.UNAUTHORIZED.value(),
                        "OAuth access token is invalid for this MCP resource");
                return;
            }
            if (oauth.scope() == null
                    || !java.util.Arrays.asList(oauth.scope().split("\\s+"))
                            .contains("mcp:tools")) {
                response.setHeader(
                        "WWW-Authenticate",
                        "Bearer resource_metadata=\""
                                + resourceMetadataUri()
                                + "\", error=\"insufficient_scope\", scope=\"mcp:tools\"");
                LOGGER.warn(
                        "mcp_auth outcome=REJECTED reason=INSUFFICIENT_SCOPE correlationId={} resource={} clientId={}",
                        correlationId,
                        resourceUri,
                        oauth.clientId());
                writeError(
                        response,
                        HttpStatus.FORBIDDEN.value(),
                        "OAuth token does not grant MCP tool access");
                return;
            }
            request.setAttribute(CATALOG_ATTRIBUTE, catalog);
            request.setAttribute(SERVICE_AUTHORIZATION_ATTRIBUTE, serviceAuthorization);
            request.setAttribute(OAUTH_ACCESS_TOKEN_ATTRIBUTE, oauthAccessToken);
            request.setAttribute(OAUTH_CONTEXT_ATTRIBUTE, oauth);
            request.setAttribute(CORRELATION_ATTRIBUTE, correlationId.toString());
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Correlation-ID", correlationId.toString());
            chain.doFilter(request, response);
        } catch (RestClientResponseException exception) {
            writeError(
                    response,
                    HttpStatus.BAD_GATEWAY.value(),
                    "Framework rejected or could not validate the MCP server identity");
        } catch (RestClientException | IllegalStateException exception) {
            writeError(
                    response,
                    HttpStatus.BAD_GATEWAY.value(),
                    "Framework Auth or Gate is unavailable");
        }
    }

    private String resourceMetadataUri() {
        URI resource = URI.create(resourceUri);
        String path = resource.getRawPath();
        return resource.getScheme()
                + "://"
                + resource.getRawAuthority()
                + "/.well-known/oauth-protected-resource"
                + (path == null || path.isBlank() || ROOT_PATH.equals(path) ? "" : path);
    }

    private void writeError(HttpServletResponse response, int status, String message)
            throws IOException {
        response.setStatus(status);
        response.setHeader("Cache-Control", "no-store");
        response.setContentType("application/json");
        mapper.writeValue(response.getWriter(), Map.of("status", status, "error", message));
    }

    private static final class ServletHeaderAccessor implements HeaderAccessor {

        private final HttpServletRequest request;

        private ServletHeaderAccessor(HttpServletRequest request) {
            this.request = request;
        }

        @Override
        public List<String> getHeader(String name) {
            return Collections.list(request.getHeaders(name));
        }

        @Override
        public List<String> getHeaderNames() {
            return Collections.list(request.getHeaderNames());
        }
    }
}
