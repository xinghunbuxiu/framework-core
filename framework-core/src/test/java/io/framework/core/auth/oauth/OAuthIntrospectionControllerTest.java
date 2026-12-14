package io.framework.core.auth.oauth;

import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.core.auth.human.HumanTokenService;
import io.framework.core.auth.service.ServiceTokenService;
class OAuthIntrospectionControllerTest {
    private final ServiceTokenService serviceTokens = mock(ServiceTokenService.class);
    private final OAuthTokenService oauthTokens = mock(OAuthTokenService.class);
    private final HumanTokenService humanTokens = mock(HumanTokenService.class);
    private final OAuthIntrospectionController controller =
        new OAuthIntrospectionController(serviceTokens, oauthTokens, humanTokens, "mcp-service");

    private final AuthenticatedContext trustedService = new AuthenticatedContext(
        "mcp-service", UUID.randomUUID(), null, Map.of());
    private final AuthenticatedContext untrustedService = new AuthenticatedContext(
        "other-service", UUID.randomUUID(), null, Map.of());

    @Test
    void introspectRequiresTrustedServiceClientAndReturnsTokenState() {
        when(serviceTokens.validate("Bearer service-token")).thenReturn(trustedService);
        when(oauthTokens.introspect("access", "https://mcp.example/mcp"))
            .thenReturn(new OAuthTokenService.TokenIntrospection(
                true, "client-a", UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                "https://mcp.example/mcp", "mcp:tools", 1_700_000_000L));

        var result = controller.introspect("Bearer service-token",
            new OAuthIntrospectionController.IntrospectionRequest("access", "https://mcp.example/mcp"));

        assertThat(result.active()).isTrue();
        assertThat(result.scope()).isEqualTo("mcp:tools");
        verify(oauthTokens).introspect("access", "https://mcp.example/mcp");
    }

    @Test
    void introspectRejectsUntrustedServiceClients() {
        when(serviceTokens.validate("Bearer service-token")).thenReturn(untrustedService);

        assertThatThrownBy(() -> controller.introspect("Bearer service-token",
            new OAuthIntrospectionController.IntrospectionRequest("access", "https://mcp.example/mcp")))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(oauthTokens, humanTokens);
    }

    @Test
    void delegateHumanRejectsInactiveOrScopeInsufficientTokens() {
        when(serviceTokens.validate("Bearer service-token")).thenReturn(trustedService);
        when(oauthTokens.introspect("inactive", "https://mcp.example/mcp"))
            .thenReturn(OAuthTokenService.TokenIntrospection.inactive());
        when(oauthTokens.introspect("narrow", "https://mcp.example/mcp"))
            .thenReturn(new OAuthTokenService.TokenIntrospection(
                true, "client-a", UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                "https://mcp.example/mcp", "openid", 1_700_000_000L));

        assertThatThrownBy(() -> controller.delegateHuman("Bearer service-token",
            new OAuthIntrospectionController.IntrospectionRequest("inactive", "https://mcp.example/mcp")))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> controller.delegateHuman("Bearer service-token",
            new OAuthIntrospectionController.IntrospectionRequest("narrow", "https://mcp.example/mcp")))
            .isInstanceOf(ResponseStatusException.class)
            .satisfies(exception -> assertThat(((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED));
        verifyNoInteractions(humanTokens);
    }

    @Test
    void delegateHumanIssuesAssertionOnlyForActiveMcpToolsScope() {
        UUID humanId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        when(serviceTokens.validate("Bearer service-token")).thenReturn(trustedService);
        when(oauthTokens.introspect("access", "https://mcp.example/mcp"))
            .thenReturn(new OAuthTokenService.TokenIntrospection(
                true, "client-a", humanId.toString(), sessionId.toString(),
                "https://mcp.example/mcp", "mcp:tools profile", 1_700_000_000L));
        when(humanTokens.issueDelegatedAccess(sessionId, humanId))
            .thenReturn(new HumanTokenService.TokenIssue("delegated", "Bearer", 300, sessionId, null));

        var result = controller.delegateHuman("Bearer service-token",
            new OAuthIntrospectionController.IntrospectionRequest("access", "https://mcp.example/mcp"));

        assertThat(result.authorization()).isEqualTo("Bearer delegated");
        assertThat(result.expiresIn()).isEqualTo(300);
        verify(humanTokens).issueDelegatedAccess(sessionId, humanId);
    }
}
