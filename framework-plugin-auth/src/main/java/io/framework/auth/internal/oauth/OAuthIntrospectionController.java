package io.framework.auth.internal.oauth;

import io.framework.api.app.CallerApps;
import io.framework.api.security.AuthenticatedContext;
import io.framework.api.security.AuthenticationEvents;
import io.framework.api.security.CorrelationContext;
import io.framework.api.security.FrameworkBuiltInServices;
import io.framework.auth.internal.human.DelegatedHumanAssertionService;
import io.framework.auth.internal.service.ServiceTokenService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/oauth")
public class OAuthIntrospectionController {
    private final ServiceTokenService serviceTokens;
    private final OAuthTokenService oauthTokens;
    private final DelegatedHumanAssertionService delegatedAssertions;

    @Autowired(required = false)
    private AuthenticationEvents runtimeEvents;

    public OAuthIntrospectionController(
            ServiceTokenService serviceTokens,
            OAuthTokenService oauthTokens,
            DelegatedHumanAssertionService delegatedAssertions) {
        this.serviceTokens = serviceTokens;
        this.oauthTokens = oauthTokens;
        this.delegatedAssertions = delegatedAssertions;
    }

    @PostMapping("/introspect")
    public OAuthIntrospectionResponse introspect(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody IntrospectionRequest request,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        AuthenticatedContext service = requireTrustedService(authorization);
        OAuthTokenService.TokenIntrospection result =
                oauthTokens.introspect(request.token(), request.resource());
        if (!result.active()) {
            emitAuth(
                    "OAUTH_INTROSPECT",
                    AuthenticationEvents.Outcome.REJECTED,
                    "INACTIVE_TOKEN",
                    null,
                    service.serviceNodeId(),
                    HttpStatus.OK.value(),
                    "Introspection returned inactive for requested resource");
        }
        return new OAuthIntrospectionResponse(
                result.active(),
                result.clientId(),
                result.subject(),
                result.sessionId(),
                result.resource(),
                result.scope(),
                result.expiresAt());
    }

    @PostMapping("/delegate-human")
    public DelegatedHumanAssertion delegateHuman(
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody IntrospectionRequest request,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Pragma", "no-cache");
        AuthenticatedContext service = requireTrustedService(authorization);
        OAuthTokenService.TokenIntrospection token =
                oauthTokens.introspect(request.token(), request.resource());
        if (!token.active()
                || token.scope() == null
                || !java.util.Arrays.asList(token.scope().split("\\s+")).contains("mcp:tools")) {
            emitAuth(
                    "HUMAN_DELEGATE",
                    AuthenticationEvents.Outcome.REJECTED,
                    "DELEGATE_DENIED",
                    null,
                    service.serviceNodeId(),
                    HttpStatus.UNAUTHORIZED.value(),
                    "Delegated HUMAN assertion denied");
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "OAuth token is inactive or lacks the MCP tools scope");
        }
        var delegated = delegatedAssertions.issue(service, token, CorrelationContext.current());
        emitAuth(
                "HUMAN_DELEGATE",
                AuthenticationEvents.Outcome.SUCCEEDED,
                "DELEGATE_OK",
                java.util.UUID.fromString(token.subject()),
                service.serviceNodeId(),
                HttpStatus.OK.value(),
                "Delegated HUMAN assertion issued");
        return new DelegatedHumanAssertion(delegated.authorization(), delegated.expiresIn());
    }

    private void emitAuth(
            String operation,
            AuthenticationEvents.Outcome outcome,
            String reasonCode,
            java.util.UUID humanNodeId,
            java.util.UUID serviceNodeId,
            Integer httpStatus,
            String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(
                CorrelationContext.current(),
                "OAUTH",
                operation,
                outcome,
                reasonCode,
                humanNodeId,
                serviceNodeId,
                httpStatus);
    }

    private AuthenticatedContext requireTrustedService(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer "))
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "SERVICE bearer token is required");
        AuthenticatedContext service = serviceTokens.validate(authorization);
        var caller =
                CallerApps.find(service)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.FORBIDDEN,
                                                "SERVICE caller is not a registered Framework App"));
        if (!FrameworkBuiltInServices.MCP_APP_NODE_ID.equals(caller.appNodeId())
                || !FrameworkBuiltInServices.MCP_APP_CODE.equals(caller.ownerAppCode()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "SERVICE client is not allowed to delegate HUMAN access");
        return service;
    }

    public record DelegatedHumanAssertion(String authorization, long expiresIn) {}

    public record OAuthIntrospectionResponse(
            boolean active,
            String clientId,
            String subject,
            String sessionId,
            String resource,
            String scope,
            long expiresAt) {}

    public record IntrospectionRequest(@NotBlank String token, @NotBlank String resource) {}
}
