package io.framework.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.mcp.gate.ActionCatalog;
import io.framework.mcp.gate.GateClient;
import io.framework.mcp.gate.OAuthTokenIntrospection;
import io.framework.mcp.security.FrameworkServiceTokenProvider;
import io.modelcontextprotocol.modern.McpSchema.CallToolResult;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.McpSchema.Tool;
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "framework.mcp.framework-base-url=https://framework-core.test",
            "framework.mcp.resource-uri=https://mcp.example.test/mcp",
            "framework.mcp.service.client-id=mcp-service",
            "framework.mcp.service.client-secret=test-service-secret",
            "framework.mcp.security.allowed-origins[0]=https://console.example.test",
            "framework.mcp.security.allowed-hosts[0]=localhost:*"
        })
class FrameworkMcpProtocolIntegrationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockBean GateClient gate;
    @MockBean FrameworkServiceTokenProvider serviceTokens;

    @Test
    void currentProtocolDiscoversListsAndInvokesOnlyThroughGate() throws Exception {
        var inputSchema =
                mapper.readTree(
                        """
            {"type":"object","properties":{"value":{"type":"string"}},"required":["value"],"additionalProperties":false}
            """);
        var outputSchema =
                mapper.readTree(
                        """
            {"type":"object","properties":{"ok":{"type":"boolean"}},"required":["ok"],"additionalProperties":false}
            """);
        var action =
                new ActionCatalog.ActionDescriptor(
                        "demo.human-only",
                        "demo",
                        "APP.demo",
                        inputSchema,
                        outputSchema,
                        false,
                        true);
        var serviceOnly =
                new ActionCatalog.ActionDescriptor(
                        "demo.service-only",
                        "demo",
                        "APP.demo",
                        inputSchema,
                        outputSchema,
                        true,
                        false);
        var dualPrincipal =
                new ActionCatalog.ActionDescriptor(
                        "demo.dual", "demo", "APP.demo", inputSchema, outputSchema, true, true);
        when(serviceTokens.authorization()).thenReturn("Bearer service-token");
        when(gate.catalog("Bearer service-token"))
                .thenReturn(
                        new ActionCatalog(
                                2, List.of(action, serviceOnly, dualPrincipal), List.of()));
        when(gate.introspect("oauth-token", "https://mcp.example.test/mcp", "Bearer service-token"))
                .thenReturn(
                        new OAuthTokenIntrospection(
                                true,
                                "client-a",
                                "human-a",
                                "session-a",
                                "https://mcp.example.test/mcp",
                                "mcp:tools",
                                1_900_000_000L));
        when(gate.delegateHuman(
                        "oauth-token", "https://mcp.example.test/mcp", "Bearer service-token"))
                .thenReturn("Bearer human-token");
        when(gate.invoke(
                        eq(action),
                        any(JsonNode.class),
                        eq("Bearer service-token"),
                        eq("Bearer human-token"),
                        anyString()))
                .thenReturn(mapper.readTree("{\"ok\":true}"));

        String correlationId = UUID.randomUUID().toString();
        HttpClientMcpTransport transport =
                HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
                        .requestCustomizer(
                                McpHttpRequestCustomizer.fromSync(
                                        (request, headers, context) -> {
                                            headers.set("Authorization", "Bearer oauth-token");
                                            headers.set("X-Correlation-ID", correlationId);
                                        }))
                        .build();
        McpSyncClient client =
                McpClient.sync(transport)
                        .clientInfo(Implementation.builder("framework-mcp-test", "1.0.0").build())
                        .build();

        var discovery = client.discover();
        assertThat(discovery).isNotNull();
        List<Tool> tools = client.listTools().list().tools();
        assertThat(tools).extracting(Tool::name).containsExactly("demo.human-only");
        assertThat(tools).extracting(Tool::name).doesNotContain("demo.service-only", "demo.dual");

        CallToolResult result =
                client.tool("demo.human-only").arguments(Map.of("value", "hello")).call();
        assertThat(result.structuredContent()).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) result.structuredContent()).get("ok")).isEqualTo(true);

        verify(gate, atLeast(3)).catalog("Bearer service-token");
        verify(gate, atLeast(3))
                .introspect("oauth-token", "https://mcp.example.test/mcp", "Bearer service-token");
        verify(gate, atLeast(1))
                .delegateHuman(
                        "oauth-token", "https://mcp.example.test/mcp", "Bearer service-token");
        verify(gate)
                .invoke(
                        eq(action),
                        argThat(input -> "hello".equals(input.path("value").asText())),
                        eq("Bearer service-token"),
                        eq("Bearer human-token"),
                        eq(correlationId));
    }

    @Test
    void deniedGateActionIsReturnedAsMcpToolError() throws Exception {
        var schema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false}
            """);
        var action =
                new ActionCatalog.ActionDescriptor(
                        "demo.denied", "demo", "APP.demo", schema, schema, false, true);
        when(serviceTokens.authorization()).thenReturn("Bearer service-token");
        when(gate.catalog("Bearer service-token"))
                .thenReturn(new ActionCatalog(2, List.of(action), List.of()));
        when(gate.introspect("oauth-token", "https://mcp.example.test/mcp", "Bearer service-token"))
                .thenReturn(
                        new OAuthTokenIntrospection(
                                true,
                                "client-a",
                                "human-a",
                                "session-a",
                                "https://mcp.example.test/mcp",
                                "mcp:tools",
                                1_900_000_000L));
        when(gate.delegateHuman(
                        "oauth-token", "https://mcp.example.test/mcp", "Bearer service-token"))
                .thenReturn("Bearer human-token");
        when(gate.invoke(
                        eq(action),
                        any(JsonNode.class),
                        eq("Bearer service-token"),
                        eq("Bearer human-token"),
                        anyString()))
                .thenThrow(
                        new org.springframework.web.client.HttpClientErrorException(
                                org.springframework.http.HttpStatus.FORBIDDEN));

        McpSyncClient client = client();
        assertThat(client.listTools().list().tools())
                .extracting(Tool::name)
                .containsExactly("demo.denied");

        CallToolResult result = client.tool("demo.denied").arguments(Map.of()).call();

        assertThat(result.isError()).isTrue();
        assertThat(result.content()).isNotEmpty();
        verify(gate)
                .invoke(
                        eq(action),
                        any(JsonNode.class),
                        eq("Bearer service-token"),
                        eq("Bearer human-token"),
                        anyString());
        verify(gate)
                .delegateHuman(
                        "oauth-token", "https://mcp.example.test/mcp", "Bearer service-token");
    }

    @Test
    void humanRequiredToolDoesNotFallBackToServiceWhenDelegationFails() throws Exception {
        var schema =
                mapper.readTree(
                        """
            {"type":"object","additionalProperties":false}
            """);
        var action =
                new ActionCatalog.ActionDescriptor(
                        "demo.human", "demo", "APP.demo", schema, schema, false, true);
        when(serviceTokens.authorization()).thenReturn("Bearer service-token");
        when(gate.catalog("Bearer service-token"))
                .thenReturn(new ActionCatalog(2, List.of(action), List.of()));
        when(gate.introspect("oauth-token", "https://mcp.example.test/mcp", "Bearer service-token"))
                .thenReturn(
                        new OAuthTokenIntrospection(
                                true,
                                "client-a",
                                "human-a",
                                "session-a",
                                "https://mcp.example.test/mcp",
                                "mcp:tools",
                                1_900_000_000L));
        when(gate.delegateHuman(
                        "oauth-token", "https://mcp.example.test/mcp", "Bearer service-token"))
                .thenThrow(
                        new org.springframework.web.client.HttpClientErrorException(
                                org.springframework.http.HttpStatus.UNAUTHORIZED));

        CallToolResult result = client().tool("demo.human").arguments(Map.of()).call();

        assertThat(result.isError()).isTrue();
        verify(gate, atLeastOnce())
                .delegateHuman(
                        "oauth-token", "https://mcp.example.test/mcp", "Bearer service-token");
        verify(gate, never()).invoke(any(), any(), any(), any(), any());
    }

    @Test
    void invalidActionInputIsRejectedByMcpSchemaValidationBeforeGate() throws Exception {
        var schema =
                mapper.readTree(
                        """
            {"type":"object","properties":{"requiredValue":{"type":"string"}},
             "required":["requiredValue"],"additionalProperties":false}
            """);
        var action =
                new ActionCatalog.ActionDescriptor(
                        "demo.validated", "demo", "APP.demo", schema, schema, false, true);
        when(serviceTokens.authorization()).thenReturn("Bearer service-token");
        when(gate.catalog("Bearer service-token"))
                .thenReturn(new ActionCatalog(2, List.of(action), List.of()));
        when(gate.introspect("oauth-token", "https://mcp.example.test/mcp", "Bearer service-token"))
                .thenReturn(
                        new OAuthTokenIntrospection(
                                true,
                                "client-a",
                                "human-a",
                                "session-a",
                                "https://mcp.example.test/mcp",
                                "mcp:tools",
                                1_900_000_000L));
        McpSyncClient client = client();
        assertThat(client.listTools().list().tools())
                .extracting(Tool::name)
                .containsExactly("demo.validated");

        CallToolResult result =
                client.tool("demo.validated").arguments(Map.of("unexpected", true)).call();

        assertThat(result.isError()).isTrue();
        verify(gate, never()).invoke(any(), any(), any(), any(), any());
        verify(gate, never()).delegateHuman(anyString(), anyString(), anyString());
        verify(gate, atLeastOnce()).catalog("Bearer service-token");
    }

    private McpSyncClient client() {
        HttpClientMcpTransport transport =
                HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
                        .requestCustomizer(
                                McpHttpRequestCustomizer.fromSync(
                                        (request, headers, context) ->
                                                headers.set("Authorization", "Bearer oauth-token")))
                        .build();
        return McpClient.sync(transport)
                .clientInfo(Implementation.builder("framework-mcp-negative-test", "1.0.0").build())
                .build();
    }
}
