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
import io.modelcontextprotocol.modern.client.McpClient;
import io.modelcontextprotocol.modern.client.McpSyncClient;
import io.modelcontextprotocol.modern.client.transport.HttpClientMcpTransport;
import io.modelcontextprotocol.modern.client.transport.McpHttpRequestCustomizer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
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
class FrameworkMcpConcurrentIdentityIsolationTest {
    private static final String RESOURCE = "https://mcp.example.test/mcp";
    private static final String SERVICE = "Bearer service-token";

    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    @MockBean GateClient gate;
    @MockBean FrameworkServiceTokenProvider serviceTokens;

    @Test
    void concurrentHumanRequestsNeverExchangeOAuthOrDelegatedIdentityContext() throws Exception {
        var inputSchema =
                mapper.readTree(
                        """
            {"type":"object","properties":{"marker":{"type":"string"}},
             "required":["marker"],"additionalProperties":false}
            """);
        var outputSchema =
                mapper.readTree(
                        """
            {"type":"object","properties":{"ok":{"type":"boolean"}},
             "required":["ok"],"additionalProperties":false}
            """);
        // Shared MCP delegates HUMAN-only actions; App-bound SERVICE actions stay outside its
        // catalog.
        var action =
                new ActionCatalog.ActionDescriptor(
                        "demo.identity",
                        "demo",
                        "APP.demo",
                        inputSchema,
                        outputSchema,
                        false,
                        true);
        when(serviceTokens.authorization()).thenReturn(SERVICE);
        when(gate.catalog(SERVICE)).thenReturn(new ActionCatalog(2, List.of(action), List.of()));
        when(gate.introspect(anyString(), eq(RESOURCE), eq(SERVICE)))
                .thenAnswer(
                        invocation -> {
                            String token = invocation.getArgument(0);
                            return new OAuthTokenIntrospection(
                                    true,
                                    "client-" + token,
                                    "human-" + token,
                                    "session-" + token,
                                    RESOURCE,
                                    "mcp:tools",
                                    1_900_000_000L);
                        });
        when(gate.delegateHuman(anyString(), eq(RESOURCE), eq(SERVICE)))
                .thenAnswer(invocation -> "Bearer delegated-" + invocation.getArgument(0));

        ConcurrentLinkedQueue<String> observed = new ConcurrentLinkedQueue<>();
        doAnswer(
                        invocation -> {
                            String delegated = invocation.getArgument(3);
                            JsonNode input = invocation.getArgument(1);
                            observed.add(input.path("marker").asText() + "|" + delegated);
                            return mapper.createObjectNode().put("ok", true);
                        })
                .when(gate)
                .invoke(eq(action), any(JsonNode.class), eq(SERVICE), anyString(), anyString());

        McpSyncClient clientA = client("oauth-human-A");
        McpSyncClient clientB = client("oauth-human-B");
        clientA.discover();
        clientB.discover();
        assertThat(clientA.listTools().list().tools())
                .extracting(tool -> tool.name())
                .containsExactly("demo.identity");
        assertThat(clientB.listTools().list().tools())
                .extracting(tool -> tool.name())
                .containsExactly("demo.identity");

        CompletableFuture<CallToolResult> callA =
                CompletableFuture.supplyAsync(
                        () ->
                                clientA.tool("demo.identity")
                                        .arguments(Map.of("marker", "A"))
                                        .call());
        CompletableFuture<CallToolResult> callB =
                CompletableFuture.supplyAsync(
                        () ->
                                clientB.tool("demo.identity")
                                        .arguments(Map.of("marker", "B"))
                                        .call());

        CallToolResult resultA = callA.join();
        CallToolResult resultB = callB.join();
        assertThat(resultA).isNotNull();
        assertThat(resultB).isNotNull();
        assertThat(resultA.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(resultB.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(resultA.structuredContent()).isInstanceOf(Map.class);
        assertThat(resultB.structuredContent()).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) resultA.structuredContent()).get("ok")).isEqualTo(true);
        assertThat(((Map<?, ?>) resultB.structuredContent()).get("ok")).isEqualTo(true);

        assertThat(observed)
                .containsExactlyInAnyOrder(
                        "A|Bearer delegated-oauth-human-A", "B|Bearer delegated-oauth-human-B");
        verify(gate).delegateHuman("oauth-human-A", RESOURCE, SERVICE);
        verify(gate).delegateHuman("oauth-human-B", RESOURCE, SERVICE);
        verify(gate, never()).delegateHuman("oauth-human-A", RESOURCE, "Bearer another-service");
        verify(gate, never()).delegateHuman("oauth-human-B", RESOURCE, "Bearer another-service");
    }

    private McpSyncClient client(String oauthToken) {
        HttpClientMcpTransport transport =
                HttpClientMcpTransport.builder("http://localhost:" + port + "/mcp")
                        .requestCustomizer(
                                McpHttpRequestCustomizer.fromSync(
                                        (request, headers, context) ->
                                                headers.set(
                                                        "Authorization", "Bearer " + oauthToken)))
                        .build();
        return McpClient.sync(transport)
                .clientInfo(Implementation.builder("framework-mcp-isolation-test", "1.0.0").build())
                .build();
    }
}
