package io.framework.mcp.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class GateClientTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void introspectsResourceBoundOAuthAndExchangesDelegatedHumanAssertion() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GateClient gate =
                new GateClient(
                        builder,
                        new io.framework.mcp.config.McpProperties(
                                "https://framework.example.test",
                                "https://mcp.example.test/mcp",
                                false,
                                new io.framework.mcp.config.McpProperties.Security(
                                        java.util.List.of("https://console.example.test"),
                                        java.util.List.of("mcp.example.test"))));

        server.expect(requestTo("https://framework.example.test/oauth/introspect"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer internal-service-token"))
                .andExpect(
                        content()
                                .json(
                                        "{\"token\":\"opaque-agent-token\",\"resource\":\"https://mcp.example.test/mcp\"}"))
                .andRespond(
                        withSuccess(
                                """
                {"active":true,"clientId":"client-a","subject":"human-a","sessionId":"session-a",
                 "resource":"https://mcp.example.test/mcp","scope":"mcp:tools","expiresAt":1900000000}
                """,
                                MediaType.APPLICATION_JSON));

        server.expect(requestTo("https://framework.example.test/oauth/delegate-human"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer internal-service-token"))
                .andExpect(
                        content()
                                .json(
                                        "{\"token\":\"opaque-agent-token\",\"resource\":\"https://mcp.example.test/mcp\"}"))
                .andRespond(
                        withSuccess(
                                """
                {"authorization":"Bearer delegated-human-token","expiresIn":30}
                """,
                                MediaType.APPLICATION_JSON));

        var introspection =
                gate.introspect(
                        "opaque-agent-token",
                        "https://mcp.example.test/mcp",
                        "Bearer internal-service-token");
        assertThat(introspection.active()).isTrue();
        assertThat(introspection.clientId()).isEqualTo("client-a");
        assertThat(
                        gate.delegateHuman(
                                "opaque-agent-token",
                                "https://mcp.example.test/mcp",
                                "Bearer internal-service-token"))
                .isEqualTo("Bearer delegated-human-token");
        server.verify();
    }

    @Test
    void forwardsTransportServiceWithDelegatedHumanForHumanOnlyAction() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GateClient gate =
                new GateClient(
                        builder,
                        new io.framework.mcp.config.McpProperties(
                                "https://framework.example.test",
                                "https://mcp.example.test/mcp",
                                false,
                                new io.framework.mcp.config.McpProperties.Security(
                                        java.util.List.of("https://console.example.test"),
                                        java.util.List.of("mcp.example.test"))));
        String correlationId = UUID.randomUUID().toString();
        var action =
                new ActionCatalog.ActionDescriptor(
                        "demo.echo",
                        "demo",
                        "APP.demo",
                        mapper.readTree("{\"type\":\"object\"}"),
                        mapper.readTree("{\"type\":\"object\"}"),
                        false,
                        true);

        server.expect(requestTo("https://framework.example.test/gate/invoke"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer service-token"))
                .andExpect(
                        header("X-Delegated-Human-Authorization", "Bearer delegated-human-token"))
                .andExpect(header("X-Correlation-ID", correlationId))
                .andExpect(content().json("{\"action\":\"demo.echo\",\"input\":{\"value\":1}}"))
                .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        var result =
                gate.invoke(
                        action,
                        mapper.readTree("{\"value\":1}"),
                        "Bearer service-token",
                        "Bearer delegated-human-token",
                        correlationId);
        assertThat(result.path("ok").asBoolean()).isTrue();
        server.verify();
    }
}
