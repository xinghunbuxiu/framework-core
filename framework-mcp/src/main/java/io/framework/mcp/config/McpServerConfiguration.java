package io.framework.mcp.config;

import io.framework.mcp.security.McpServiceTokenFilter;
import io.framework.mcp.tools.FrameworkToolsRepository;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.modern.McpSchema.Implementation;
import io.modelcontextprotocol.modern.server.McpServer;
import io.modelcontextprotocol.modern.server.feature.ToolsFeature;
import io.modelcontextprotocol.modern.server.transport.HttpServletMcpTransport;
import io.modelcontextprotocol.server.transport.DefaultServerTransportSecurityValidator;
import io.modelcontextprotocol.server.transport.ServerHttpHeaderValidator;
import jakarta.servlet.http.HttpServletRequest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

@Configuration
public class McpServerConfiguration {
    @Bean
    DefaultServerTransportSecurityValidator mcpHeaderValidator(McpProperties properties) {
        return DefaultServerTransportSecurityValidator.builder()
                .allowedOrigins(properties.security().allowedOrigins())
                .allowedHosts(properties.security().allowedHosts())
                .build();
    }

    @Bean
    McpServer mcpServer(FrameworkToolsRepository tools, BuildProperties buildProperties) {
        return McpServer.builder()
                .serverInfo(
                        Implementation.builder("framework-mcp", buildProperties.getVersion())
                                .build())
                .feature(ToolsFeature.ofSync(tools))
                .build();
    }

    @Bean(destroyMethod = "closeGracefully")
    HttpServletMcpTransport httpServletMcpTransport(
            McpServer server, ServerHttpHeaderValidator headerValidator) {
        return HttpServletMcpTransport.builder(server)
                .endpoint("/mcp")
                .contextExtractor(this::extractContext)
                .httpHeaderValidator(headerValidator)
                .build();
    }

    @Bean
    ServletRegistrationBean<HttpServletMcpTransport> mcpServlet(HttpServletMcpTransport transport) {
        ServletRegistrationBean<HttpServletMcpTransport> registration =
                new ServletRegistrationBean<>(transport, "/mcp");
        registration.setName("frameworkMcpServlet");
        registration.setLoadOnStartup(1);
        registration.setAsyncSupported(true);
        return registration;
    }

    @Bean
    FilterRegistrationBean<CorsFilter> mcpCorsFilter(McpProperties properties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(properties.security().allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(
                List.of(
                        "Accept",
                        "Authorization",
                        "Content-Type",
                        "MCP-Protocol-Version",
                        "Mcp-Method",
                        "Mcp-Name",
                        "X-Correlation-ID"));
        cors.setExposedHeaders(List.of("X-Correlation-ID", "WWW-Authenticate"));
        cors.setAllowCredentials(false);
        cors.setMaxAge(600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/mcp", cors);
        FilterRegistrationBean<CorsFilter> registration =
                new FilterRegistrationBean<>(new CorsFilter(source));
        registration.setName("frameworkMcpCorsFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setUrlPatterns(List.of("/mcp"));
        registration.setAsyncSupported(true);
        return registration;
    }

    @Bean
    FilterRegistrationBean<McpServiceTokenFilter> mcpServiceTokenFilter(
            io.framework.mcp.gate.GateClient gate,
            io.framework.mcp.security.FrameworkServiceTokenProvider serviceTokens,
            ServerHttpHeaderValidator headerValidator,
            com.fasterxml.jackson.databind.ObjectMapper mapper,
            McpProperties properties) {
        FilterRegistrationBean<McpServiceTokenFilter> registration =
                new FilterRegistrationBean<>(
                        new McpServiceTokenFilter(
                                gate,
                                serviceTokens,
                                headerValidator,
                                mapper,
                                properties.resourceUri()));
        registration.setName("frameworkMcpServiceTokenFilter");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        registration.setUrlPatterns(List.of("/mcp"));
        registration.setAsyncSupported(true);
        return registration;
    }

    private McpTransportContext extractContext(HttpServletRequest request) {
        Map<String, Object> metadata = new HashMap<>();
        Object catalog = request.getAttribute(McpServiceTokenFilter.CATALOG_ATTRIBUTE);
        Object correlation = request.getAttribute(McpServiceTokenFilter.CORRELATION_ATTRIBUTE);
        Object serviceAuthorization =
                request.getAttribute(McpServiceTokenFilter.SERVICE_AUTHORIZATION_ATTRIBUTE);
        Object oauthAccessToken =
                request.getAttribute(McpServiceTokenFilter.OAUTH_ACCESS_TOKEN_ATTRIBUTE);
        Object oauthContext = request.getAttribute(McpServiceTokenFilter.OAUTH_CONTEXT_ATTRIBUTE);
        if (catalog != null) metadata.put("actionCatalog", catalog);
        if (correlation != null) metadata.put("correlationId", correlation);
        if (serviceAuthorization instanceof String value)
            metadata.put("serviceAuthorization", value);
        if (oauthAccessToken instanceof String value) metadata.put("oauthAccessToken", value);
        if (oauthContext instanceof io.framework.mcp.gate.OAuthTokenIntrospection token) {
            metadata.put("oauthContext", token);
            metadata.put("resourceUri", token.resource());
        }
        return McpTransportContext.create(metadata);
    }
}
