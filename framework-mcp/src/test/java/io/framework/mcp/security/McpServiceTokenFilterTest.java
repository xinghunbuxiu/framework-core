package io.framework.mcp.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.mcp.gate.ActionCatalog;
import io.framework.mcp.gate.GateClient;
import io.framework.mcp.gate.OAuthTokenIntrospection;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class McpServiceTokenFilterTest {
    private final GateClient gate = mock(GateClient.class);
    private final FrameworkServiceTokenProvider serviceTokens =
            mock(FrameworkServiceTokenProvider.class);
    private static final String RESOURCE = "https://mcp.example.test/mcp";
    private static final String SERVICE = "Bearer internal-service-token";

    @Test
    void rejectsInvalidHostBeforeObtainingServerIdentity() throws Exception {
        var validator = validator();
        var filter = filter(validator);
        MockHttpServletRequest request = request();
        request.addHeader("Host", "evil.example.test");
        request.addHeader("Authorization", "Bearer oauth-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(421);
        assertThat(chain.getRequest()).isNull();
        verifyNoInteractions(gate, serviceTokens);
    }

    @Test
    void rejectsInactiveOAuthTokenBeforeMcpDispatch() throws Exception {
        when(serviceTokens.authorization()).thenReturn(SERVICE);
        when(gate.catalog(SERVICE)).thenReturn(new ActionCatalog(2, List.of(), List.of()));
        when(gate.introspect("invalid-oauth-token", RESOURCE, SERVICE))
                .thenReturn(new OAuthTokenIntrospection(false, null, null, null, null, null, 0));
        var filter = filter(validator());
        MockHttpServletRequest request = request();
        request.addHeader("Host", "localhost:8080");
        request.addHeader("Authorization", "Bearer invalid-oauth-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).contains("invalid_token");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void failsClosedWhenFrameworkServiceIdentityCannotBeObtained() throws Exception {
        when(serviceTokens.authorization())
                .thenThrow(new IllegalStateException("missing server credential"));
        var filter = filter(validator());
        MockHttpServletRequest request = request();
        request.addHeader("Host", "localhost:8080");
        request.addHeader("Authorization", "Bearer oauth-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(502);
        assertThat(chain.getRequest()).isNull();
        verifyNoInteractions(gate);
    }

    @Test
    void protectsNonPostMcpTransportRequestsAsWell() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/mcp");
        request.setServletPath("/mcp");
        request.addHeader("Host", "localhost:8080");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter(validator()).doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate"))
                .contains("https://mcp.example.test/.well-known/oauth-protected-resource/mcp");
        assertThat(chain.getRequest()).isNull();
        verifyNoInteractions(gate, serviceTokens);
    }

    @Test
    void rejectsActiveTokenIssuedForAnotherResource() throws Exception {
        when(serviceTokens.authorization()).thenReturn(SERVICE);
        when(gate.catalog(SERVICE)).thenReturn(new ActionCatalog(2, List.of(), List.of()));
        when(gate.introspect("oauth-token-for-other-resource", RESOURCE, SERVICE))
                .thenReturn(
                        new OAuthTokenIntrospection(
                                true,
                                "client-a",
                                "human-a",
                                "session-a",
                                "https://other.example.test/mcp",
                                "mcp:tools",
                                1_900_000_000L));
        MockHttpServletRequest request = request();
        request.addHeader("Host", "localhost:8080");
        request.addHeader("Authorization", "Bearer oauth-token-for-other-resource");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter(validator()).doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).contains("invalid_token");
        assertThat(chain.getRequest()).isNull();
        verify(gate, never()).delegateHuman(anyString(), anyString(), anyString());
    }

    @Test
    void rejectsMissingOAuthBearerOnPost() throws Exception {
        MockHttpServletRequest request = request();
        request.addHeader("Host", "localhost:8080");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter(validator()).doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).contains("oauth-protected-resource");
        assertThat(chain.getRequest()).isNull();
        verifyNoInteractions(gate, serviceTokens);
    }

    @Test
    void rejectsInsufficientScopeWithoutDispatching() throws Exception {
        when(serviceTokens.authorization()).thenReturn(SERVICE);
        when(gate.catalog(SERVICE)).thenReturn(new ActionCatalog(2, List.of(), List.of()));
        when(gate.introspect("oauth-token", RESOURCE, SERVICE))
                .thenReturn(
                        new OAuthTokenIntrospection(
                                true,
                                "client-a",
                                "human-a",
                                "session-a",
                                RESOURCE,
                                "openid profile",
                                1_900_000_000L));
        MockHttpServletRequest request = request();
        request.addHeader("Host", "localhost:8080");
        request.addHeader("Authorization", "Bearer oauth-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter(validator()).doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader("WWW-Authenticate"))
                .contains("insufficient_scope", "mcp:tools");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void acceptsActiveResourceBoundTokenAndPropagatesAuthContext() throws Exception {
        when(serviceTokens.authorization()).thenReturn(SERVICE);
        when(gate.catalog(SERVICE)).thenReturn(new ActionCatalog(2, List.of(), List.of()));
        when(gate.introspect("oauth-token", RESOURCE, SERVICE))
                .thenReturn(
                        new OAuthTokenIntrospection(
                                true,
                                "client-a",
                                "human-a",
                                "session-a",
                                RESOURCE,
                                "mcp:tools",
                                1_900_000_000L));
        MockHttpServletRequest request = request();
        request.addHeader("Host", "localhost:8080");
        request.addHeader("Authorization", "Bearer oauth-token");
        request.addHeader("X-Correlation-ID", "00000000-0000-4000-8000-000000000099");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter(validator()).doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isSameAs(request);
        assertThat(request.getAttribute(McpServiceTokenFilter.SERVICE_AUTHORIZATION_ATTRIBUTE))
                .isEqualTo(SERVICE);
        assertThat(request.getAttribute(McpServiceTokenFilter.OAUTH_ACCESS_TOKEN_ATTRIBUTE))
                .isEqualTo("oauth-token");
        assertThat(request.getAttribute(McpServiceTokenFilter.CORRELATION_ATTRIBUTE))
                .isEqualTo("00000000-0000-4000-8000-000000000099");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        verify(gate, never()).delegateHuman(anyString(), anyString(), anyString());
    }

    @Test
    void protectsDeleteTransportAndSkipsOptionsPreflight() throws Exception {
        MockHttpServletRequest delete = new MockHttpServletRequest("DELETE", "/mcp");
        delete.setServletPath("/mcp");
        delete.addHeader("Host", "localhost:8080");
        MockHttpServletResponse deleteResponse = new MockHttpServletResponse();
        MockFilterChain deleteChain = new MockFilterChain();
        filter(validator()).doFilter(delete, deleteResponse, deleteChain);
        assertThat(deleteResponse.getStatus()).isEqualTo(401);
        assertThat(deleteChain.getRequest()).isNull();

        var filter = filter(validator());
        MockHttpServletRequest options = new MockHttpServletRequest("OPTIONS", "/mcp");
        options.setServletPath("/mcp");
        assertThat(filter.shouldNotFilter(options)).isTrue();
        verifyNoInteractions(gate, serviceTokens);
    }

    private McpServiceTokenFilter filter(DefaultServerTransportSecurityValidator validator) {
        return new McpServiceTokenFilter(
                gate, serviceTokens, validator, new ObjectMapper(), RESOURCE);
    }

    private DefaultServerTransportSecurityValidator validator() {
        return DefaultServerTransportSecurityValidator.builder()
                .allowedOrigins(List.of("https://console.example.test"))
                .allowedHosts(List.of("localhost:*"))
                .build();
    }

    private MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/mcp");
        request.setServletPath("/mcp");
        return request;
    }
}
