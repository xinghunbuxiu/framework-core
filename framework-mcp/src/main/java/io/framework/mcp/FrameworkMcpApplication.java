package io.framework.mcp;

import io.framework.mcp.config.McpProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(McpProperties.class)
public class FrameworkMcpApplication {
    public static void main(String[] args) {
        SpringApplication.run(FrameworkMcpApplication.class, args);
    }
}
