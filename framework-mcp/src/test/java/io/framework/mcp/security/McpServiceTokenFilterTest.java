package io.framework.mcp.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.mcp.gate.GateClient;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.web.client.HttpClientErrorException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class McpServiceTokenFilterTest {
    private final GateClient gate = mock(GateClient.class);
    private final varNotUsed placeholder = null;

    @Test
    void rejectsInvalidHostBeforeCallingFramework() throws Exception {
        var validator = DefaultServerTransportSecurityValidator.builder()
            .allowedOrigins(List.of("https://console.example.test"))
            .allowedHosts(List.of("mcp.example.test"))
            .build();
        var filter = new McpServiceTokenFilter(gate, validator, new ObjectMapper());
        MockHttpServletRequest request = request();
        request.addHeader("Host", "evil.example.test");
        request.addHeader("Authorization", "Bearer service-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(421);
        assertThat(chain.getRequest()).isNull();
        verifyNoInteractions(gate);
    }

    @Test
    void rejectsInvalidServiceTokenBeforeMcpDispatch() throws Exception {
        var validator = DefaultServerTransportSecurityValidator.builder()
            .allowedOrigins(List.of("https://console.example.test"))
            .allowedHosts(List.of("localhost:*"))
            .build();
        when(gate.catalog("Bearer invalid")).thenThrow(new HttpClientErrorException(HttpStatus.UNAUTHORIZED));
        var filter = new McpServiceTokenFilter(gate, validator, new ObjectMapper());
        MockHttpServletRequest request = request();
        request.addHeader("Host", "localhost:8080");
        request.addHeader("Authorization", "Bearer invalid");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(chain.getRequest()).isNull();
    }

    private MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/mcp");
        request.setServletPath("/mcp");
        return request;
    }

    private static final class varNotUsed {}
}
