package io.framework.mcp.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.mcp.gate.ActionCatalog;
import io.framework.mcp.gate.GateClient;
import io.modelcontextprotocol.server.transport.HeaderAccessor;
import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import io.modelcontextprotocol.server.transport.ServerTransportSecurityException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class McpServiceTokenFilter extends OncePerRequestFilter {
    public static final String CATALOG_ATTRIBUTE = "framework.mcp.actionCatalog";
    public static final String CORRELATION_ATTRIBUTE = "framework.mcp.correlationId";

    private final GateClient gate;
    private final ServerHttpHeaderValidator headerValidator;
    private final ObjectMapper mapper;

    public McpServiceTokenFilter(GateClient gate, ServerHttpHeaderValidator headerValidator,
                                 ObjectMapper mapper) {
        this.gate = gate;
        this.headerValidator = headerValidator;
        this.mapper = mapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"/mcp".equals(request.getServletPath()) || !"POST".equalsIgnoreCase(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        try {
            headerValidator.validate(new ServletHeaderAccessor(request));
        } catch (ServerTransportSecurityException exception) {
            writeError(response, exception.getStatusCode(), "MCP origin or host is not allowed");
            return;
        }

        String serviceAuthorization = request.getHeader("Authorization");
        if (serviceAuthorization == null || serviceAuthorization.isBlank()) {
            writeError(response, HttpStatus.UNAUTHORIZED.value(), "A SERVICE bearer token is required");
            return;
        }

        final UUID correlationId;
        try {
            String requested = request.getHeader("X-Correlation-ID");
            correlationId = requested == null ? UUID.randomUUID() : UUID.fromString(requested);
        } catch (IllegalArgumentException exception) {
            writeError(response, HttpStatus.BAD_REQUEST.value(), "X-Correlation-ID must be a UUID");
            return;
        }

        final ActionCatalog catalog;
        try {
            catalog = gate.catalog(serviceAuthorization);
        } catch (RestClientResponseException exception) {
            int upstreamStatus = exception.getStatusCode().value();
            int status = upstreamStatus == 401 || upstreamStatus == 403
                ? upstreamStatus : HttpStatus.BAD_GATEWAY.value();
            writeError(response, status, "Framework SERVICE authentication failed");
            return;
        } catch (RestClientException | IllegalStateException exception) {
            writeError(response, HttpStatus.BAD_GATEWAY.value(), "Framework Gate is unavailable");
            return;
        }

        request.setAttribute(CATALOG_ATTRIBUTE, catalog);
        request.setAttribute(CORRELATION_ATTRIBUTE, correlationId.toString());
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Correlation-ID", correlationId.toString());
        chain.doFilter(request, response);
    }

    private void writeError(HttpServletResponse response, int status, String message) throws IOException {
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
