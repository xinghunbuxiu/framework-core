package io.framework.core.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.auth.internal.service.ServiceTokenService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ServiceCredentialGateInvokerTest {
    @Test
    void mintsServiceTokenAndDispatches() {
        GateDispatcher dispatcher = mock(GateDispatcher.class);
        ServiceTokenService tokens = mock(ServiceTokenService.class);
        when(tokens.issue("delivery-client", "delivery-secret"))
                .thenReturn(
                        new io.framework.api.security.ServiceAuthentication.TokenIssue(
                                "jwt-token", "Bearer", 300));
        ServiceCredentialGateInvoker invoker =
                new ServiceCredentialGateInvoker(
                        dispatcher, tokens, "delivery-client", "delivery-secret");
        ObjectNode input = new ObjectMapper().createObjectNode().put("channelId", "ch_1");
        UUID correlationId = UUID.randomUUID();

        invoker.invoke("messaging.message.send", input, correlationId);

        ArgumentCaptor<InvocationRequest> captor = ArgumentCaptor.forClass(InvocationRequest.class);
        verify(dispatcher).dispatch(captor.capture());
        InvocationRequest request = captor.getValue();
        assertThat(request.action()).isEqualTo("messaging.message.send");
        assertThat(request.input()).isEqualTo(input);
        assertThat(request.serviceAccessToken()).isEqualTo("Bearer jwt-token");
        assertThat(request.humanAccessToken()).isNull();
        assertThat(request.delegatedHumanAssertion()).isNull();
        assertThat(request.correlationId()).isEqualTo(correlationId);
        verify(tokens).issue(eq("delivery-client"), eq("delivery-secret"));
    }

    @Test
    void failsClosedWhenCredentialsMissing() {
        ServiceCredentialGateInvoker invoker =
                new ServiceCredentialGateInvoker(
                        mock(GateDispatcher.class), mock(ServiceTokenService.class), "", "");
        assertThatThrownBy(
                        () ->
                                invoker.invoke(
                                        "messaging.message.send",
                                        new ObjectMapper().createObjectNode(),
                                        UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not configured");
    }
}
