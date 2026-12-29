package io.framework.auth.internal.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.api.app.CallerApps;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.security.FrameworkBuiltInServices;
import io.framework.auth.internal.human.DelegatedHumanAssertionService;
import io.framework.auth.internal.service.ServiceTokenService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.server.ResponseStatusException;

class OAuthIntrospectionControllerTest {
    private final ServiceTokenService serviceTokens = mock(ServiceTokenService.class);
    private final OAuthTokenService oauthTokens = mock(OAuthTokenService.class);
    private final DelegatedHumanAssertionService delegatedAssertions =
            mock(DelegatedHumanAssertionService.class);
    private final OAuthIntrospectionController controller =
            new OAuthIntrospectionController(serviceTokens, oauthTokens, delegatedAssertions);

    private final AuthenticatedContext trustedService =
            new AuthenticatedContext(
                    "generated-client-id",
                    FrameworkBuiltInServices.MCP_SERVICE_IDENTITY_NODE_ID,
                    null,
                    Map.of(
                            CallerApps.ATTR_APP_NODE_ID,
                            FrameworkBuiltInServices.MCP_APP_NODE_ID.toString(),
                            CallerApps.ATTR_APP_CODE,
                            FrameworkBuiltInServices.MCP_APP_CODE));
    private final AuthenticatedContext untrustedService =
            new AuthenticatedContext(
                    "other-service",
                    UUID.randomUUID(),
                    null,
                    Map.of(
                            CallerApps.ATTR_APP_NODE_ID,
                            UUID.randomUUID().toString(),
                            CallerApps.ATTR_APP_CODE,
                            "other.service"));

    @Test
    void introspectRequiresTrustedServiceClientAndReturnsTokenState() {
        when(serviceTokens.validate("Bearer service-token")).thenReturn(trustedService);
        when(oauthTokens.introspect("access", "https://mcp.example/mcp"))
                .thenReturn(
                        new OAuthTokenService.TokenIntrospection(
                                true,
                                UUID.randomUUID().toString(),
                                UUID.randomUUID().toString(),
                                "client-a",
                                UUID.randomUUID().toString(),
                                UUID.randomUUID().toString(),
                                "https://mcp.example/mcp",
                                "mcp:tools",
                                1_700_000_000L));

        MockHttpServletResponse response = new MockHttpServletResponse();
        var result =
                controller.introspect(
                        "Bearer service-token",
                        new OAuthIntrospectionController.IntrospectionRequest(
                                "access", "https://mcp.example/mcp"),
                        response);

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Pragma")).isEqualTo("no-cache");
        assertThat(result.active()).isTrue();
        assertThat(result.scope()).isEqualTo("mcp:tools");
        verify(oauthTokens).introspect("access", "https://mcp.example/mcp");
    }

    @Test
    void introspectRejectsUntrustedServiceClients() {
        when(serviceTokens.validate("Bearer service-token")).thenReturn(untrustedService);

        assertThatThrownBy(
                        () ->
                                controller.introspect(
                                        "Bearer service-token",
                                        new OAuthIntrospectionController.IntrospectionRequest(
                                                "access", "https://mcp.example/mcp"),
                                        new MockHttpServletResponse()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(oauthTokens, delegatedAssertions);
    }

    @Test
    void delegateHumanRejectsInactiveOrScopeInsufficientTokens() {
        when(serviceTokens.validate("Bearer service-token")).thenReturn(trustedService);
        when(oauthTokens.introspect("inactive", "https://mcp.example/mcp"))
                .thenReturn(OAuthTokenService.TokenIntrospection.inactive());
        when(oauthTokens.introspect("narrow", "https://mcp.example/mcp"))
                .thenReturn(
                        new OAuthTokenService.TokenIntrospection(
                                true,
                                UUID.randomUUID().toString(),
                                UUID.randomUUID().toString(),
                                "client-a",
                                UUID.randomUUID().toString(),
                                UUID.randomUUID().toString(),
                                "https://mcp.example/mcp",
                                "openid",
                                1_700_000_000L));

        assertThatThrownBy(
                        () ->
                                controller.delegateHuman(
                                        "Bearer service-token",
                                        new OAuthIntrospectionController.IntrospectionRequest(
                                                "inactive", "https://mcp.example/mcp"),
                                        new MockHttpServletResponse()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(
                        () ->
                                controller.delegateHuman(
                                        "Bearer service-token",
                                        new OAuthIntrospectionController.IntrospectionRequest(
                                                "narrow", "https://mcp.example/mcp"),
                                        new MockHttpServletResponse()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.UNAUTHORIZED));
        verifyNoInteractions(delegatedAssertions);
    }

    @Test
    void delegateHumanIssuesAssertionOnlyForActiveMcpToolsScope() {
        UUID humanId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        when(serviceTokens.validate("Bearer service-token")).thenReturn(trustedService);
        when(oauthTokens.introspect("access", "https://mcp.example/mcp"))
                .thenReturn(
                        new OAuthTokenService.TokenIntrospection(
                                true,
                                UUID.randomUUID().toString(),
                                UUID.randomUUID().toString(),
                                "client-a",
                                humanId.toString(),
                                sessionId.toString(),
                                "https://mcp.example/mcp",
                                "mcp:tools profile",
                                1_700_000_000L));
        when(delegatedAssertions.issue(eq(trustedService), any(), any()))
                .thenReturn(
                        new DelegatedHumanAssertionService.IssuedAssertion("Bearer delegated", 30));

        MockHttpServletResponse response = new MockHttpServletResponse();
        var result =
                controller.delegateHuman(
                        "Bearer service-token",
                        new OAuthIntrospectionController.IntrospectionRequest(
                                "access", "https://mcp.example/mcp"),
                        response);

        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Pragma")).isEqualTo("no-cache");
        assertThat(result.authorization()).isEqualTo("Bearer delegated");
        assertThat(result.expiresIn()).isEqualTo(30);
        verify(delegatedAssertions).issue(eq(trustedService), any(), any());
    }
}
