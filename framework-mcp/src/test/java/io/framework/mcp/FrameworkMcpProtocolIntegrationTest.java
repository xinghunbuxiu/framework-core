package io.framework.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.mcp.gate.ActionCatalog;
import io.framework.mcp.gate.GateClient;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "framework.mcp.framework-base-url=https://framework-core.test",
    "framework.mcp.security.allowed-origins[0]=https://console.example.test",
    "framework.mcp.security.allowed-hosts[0]=localhost:*"
})
class FrameworkMcpProtocolIntegrationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockBean GateClient gate;

    @Test
    void currentProtocolDiscoversListsAndInvokesOnlyThroughGate() throws Exception {
        var inputSchema = mapper.readTree("""
            {"type":"object","properties":{"value":{"type":"string"}},"required":["value"],"additionalProperties":false}
            """);
        var outputSchema = mapper.readTree("""
            {"type":"object","properties":{"ok":{"type":"boolean"}},"required":["ok"],"additionalProperties":false}
            """);
        var action = new ActionCatalog.ActionDescriptor("demo.echo", inputSchema, outputSchema, true, true);
        when(gate.catalog("Bearer service-token")).thenReturn(new ActionCatalog(1, List.of(action)));
        when(gate.invoke(eq(action), any(JsonNode.class), eq("Bearer service-token"),
            eq("Bearer human-token"), anyString())).thenReturn(mapper.readTree("{\"ok\":true}"));

        String correlationId = UUID.randomUUID().toString();
        HttpClientMcpTransport transport = HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
            .requestCustomizer(McpHttpRequestCustomizer.fromSync((request, headers, context) -> {
                headers.set("Authorization", "Bearer service-token");
                headers.set("X-Human-Authorization", "Bearer human-token");
                headers.set("X-Correlation-ID", correlationId);
            }))
            .build();
        McpSyncClient client = McpClient.sync(transport)
            .clientInfo(Implementation.builder("framework-mcp-test", "1.0.0").build())
            .build();

        var discovery = client.discover();
        assertThat(discovery).isNotNull();
        List<Tool> tools = client.listTools().list().tools();
        assertThat(tools).extracting(Tool::name).containsExactly("demo.echo");

        CallToolResult result = client.tool("demo.echo")
            .arguments(Map.of("value", "hello"))
            .call();
        assertThat(result.structuredContent()).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) result.structuredContent()).get("ok")).isEqualTo(true);

        verify(gate, atLeast(3)).catalog("Bearer service-token");
        verify(gate).invoke(eq(action), argThat(input -> "hello".equals(input.path("value").asText())),
            eq("Bearer service-token"), eq("Bearer human-token"), eq(correlationId));
    }
}
