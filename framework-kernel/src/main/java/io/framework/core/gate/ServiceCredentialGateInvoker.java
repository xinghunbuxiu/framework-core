package io.framework.core.gate;

import io.framework.api.gate.ServiceActionInvoker;

import com.fasterxml.jackson.databind.JsonNode;
import io.framework.core.auth.service.ServiceTokenService;
import io.framework.core.gate.GateDispatcher;
import io.framework.core.gate.InvocationRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 使用 Host 配置的 Client Credentials 签发 SERVICE token，再经 {@link GateDispatcher} 唤起（ADR-0070）。
 * 未配置时 fail closed。
 */
@Component
public class ServiceCredentialGateInvoker implements ServiceActionInvoker {
    private final GateDispatcher dispatcher;
    private final ServiceTokenService serviceTokens;
    private final String clientId;
    private final String clientSecret;

    public ServiceCredentialGateInvoker(
        GateDispatcher dispatcher,
        ServiceTokenService serviceTokens,
        @Value("${framework.gate.service-invoke.client-id:${framework.event.gate-invoke.client-id:}}") String clientId,
        @Value("${framework.gate.service-invoke.client-secret:${framework.event.gate-invoke.client-secret:}}") String clientSecret
    ) {
        this.dispatcher = dispatcher;
        this.serviceTokens = serviceTokens;
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret;
    }

    @Override
    public void invoke(String actionId, JsonNode input, UUID correlationId) {
        if (clientId.isBlank() || clientSecret.isBlank())
            throw new IllegalStateException(
                "framework.gate.service-invoke.client-id/secret not configured");
        ServiceTokenService.TokenIssue issued = serviceTokens.issue(clientId, clientSecret);
        dispatcher.dispatch(new InvocationRequest(
            actionId,
            input,
            "Bearer " + issued.accessToken(),
            null,
            null,
            correlationId));
    }
}
