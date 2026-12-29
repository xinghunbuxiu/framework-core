package io.framework.core.gate;

import com.fasterxml.jackson.databind.JsonNode;
import io.framework.api.gate.ServiceActionInvoker;
import io.framework.api.security.ServiceAuthentication;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 使用 Host 配置的 Client Credentials 签发 SERVICE token，再经 {@link GateDispatcher} 唤起（ADR-0070）。 未配置时 fail
 * closed。
 */
@Component
public class ServiceCredentialGateInvoker implements ServiceActionInvoker {
    private final GateDispatcher dispatcher;
    private final ServiceAuthentication serviceTokens;
    private final String clientId;
    private final String clientSecret;

    public ServiceCredentialGateInvoker(
            GateDispatcher dispatcher,
            ServiceAuthentication serviceTokens,
            @Value("${framework.gate.service-invoke.client-id:}") String clientId,
            @Value("${framework.gate.service-invoke.client-secret:}") String clientSecret) {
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
        io.framework.api.security.ServiceAuthentication.TokenIssue issued =
                serviceTokens.issue(clientId, clientSecret);
        dispatcher.dispatch(
                new InvocationRequest(
                        actionId,
                        input,
                        "Bearer " + issued.accessToken(),
                        null,
                        null,
                        correlationId));
    }
}
