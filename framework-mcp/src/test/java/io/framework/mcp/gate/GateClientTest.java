package io.framework.mcp.gate;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GateClientTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void forwardsOnlyThePrincipalsRequiredByTheDeclaredAction() throws Exception {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        GateClient gate = new GateClient(builder, new io.framework.mcp.config.McpProperties(
            "https://framework.example.test",
            new io.framework.mcp.config.McpProperties.Security(
                java.util.List.of("https://console.example.test"), java.util.List.of("mcp.example.test"))));
        String correlationId = UUID.randomUUID().toString();
        var action = new ActionCatalog.ActionDescriptor("demo.echo",
            mapper.readTree("{\"type\":\"object\"}"),
            mapper.readTree("{\"type\":\"object\"}"), true, true);

        server.expect(requestTo("https://framework.example.test/gate/invoke"))
            .andExpect(method(org.springframework.http.HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer service-token"))
            .andExpect(header("X-Human-Authorization", "Bearer human-token"))
            .andExpect(header("X-Correlation-ID", correlationId))
            .andExpect(content().json("{\"action\":\"demo.echo\",\"input\":{\"value\":1}}"))
            .andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));

        var result = gate.invoke(action, mapper.readTree("{\"value\":1}"),
            "Bearer service-token", "Bearer human-token", correlationId);
        assertThat(result.path("ok").asBoolean()).isTrue();
        server.verify();
    }
}
