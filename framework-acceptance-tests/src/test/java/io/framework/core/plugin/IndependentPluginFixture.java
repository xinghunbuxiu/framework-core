package io.framework.core.plugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import javax.tools.ToolProvider;

/**
 * Compiled outside the reactor: no Core source, POM entry, host library or business API library.
 */
final class IndependentPluginFixture {
    private IndependentPluginFixture() {}

    static Path build(Path directory) throws Exception {
        Path source = directory.resolve("OrdersPlugin.java");
        Path classes = Files.createDirectory(directory.resolve("company-classes"));
        Files.writeString(
                source,
                """
            package company.orders;
            import io.framework.api.plugin.*;
            import org.springframework.context.annotation.*;
            import com.fasterxml.jackson.databind.ObjectMapper;
            import java.util.*;
            public final class OrdersPlugin implements FrameworkPluginProvider {
                public interface Orders { Receipt echo(String message); }
                public record Receipt(String message) {}
                @Configuration(proxyBeanMethods=false)
                public static class Runtime {
                    @Bean java.util.concurrent.atomic.AtomicBoolean failCleanup() {
                        return new java.util.concurrent.atomic.AtomicBoolean();
                    }
                    @Bean Orders orders(java.util.concurrent.atomic.AtomicBoolean failCleanup) {
                        return message -> { if (message.equals("fail-cleanup")) failCleanup.set(true); return new Receipt(message); };
                    }
                    @Bean PluginLifecycle lifecycle(java.util.concurrent.atomic.AtomicBoolean failCleanup) {
                        return new PluginLifecycle() {
                            public void registerForOwner(String id) {}
                            public void unregisterForOwner(String id) {
                                if (failCleanup.getAndSet(false)) throw new IllegalStateException("retryable company cleanup");
                            }
                        };
                    }
                    @Bean PluginServiceExport<Orders> export(Orders orders) {
                        return new PluginServiceExport<>("company.orders", "company.orders.store", "1.0.0", Orders.class, orders);
                    }
                }
                public String pluginId() { return "company.orders"; }
                public Collection<Class<?>> runtimeConfiguration() { return List.of(Runtime.class); }
                public Collection<NodeContribution> contribute(PluginContext context) {
                    return List.of(new NodeContribution("orders", Map.of("company.orders.echo", (input, auth) ->
                        new ObjectMapper().valueToTree(context.service("company.orders.store", Orders.class)
                            .echo(input.path("message").asText())))));
                }
            }
            """);
        String classpath =
                System.getProperty(
                        "surefire.test.class.path", System.getProperty("java.class.path"));
        int result =
                ToolProvider.getSystemJavaCompiler()
                        .run(
                                null,
                                null,
                                null,
                                "--release",
                                "17",
                                "-classpath",
                                classpath,
                                "-d",
                                classes.toString(),
                                source.toString());
        if (result != 0)
            throw new IllegalStateException("Independent plugin fixture compilation failed");
        Path jarPath = directory.resolve("company-orders.jar");
        try (var jar = new JarOutputStream(Files.newOutputStream(jarPath));
                var paths = Files.walk(classes)) {
            for (Path file : paths.filter(Files::isRegularFile).toList()) {
                add(jar, classes.relativize(file).toString(), Files.readAllBytes(file));
            }
            add(
                    jar,
                    "META-INF/services/io.framework.api.plugin.FrameworkPluginProvider",
                    "company.orders.OrdersPlugin");
            add(jar, "META-INF/framework/README.md", "# 公司订单插件\n完整独立插件安装验收。\n");
            add(jar, "META-INF/framework/AI_CONTRACT.md", "# 边界\n仅处理本插件订单，无核心业务依赖。\n");
            add(
                    jar,
                    "META-INF/framework/db/company.orders/V1__orders.sql",
                    "CREATE TABLE fw_plugin_orders_record (id UUID PRIMARY KEY);");
            add(
                    jar,
                    "META-INF/framework/plugin.json",
                    """
                {"schemaVersion":2,"pluginId":"company.orders","pluginVersion":"0.1.0-SNAPSHOT",
                 "frameworkApi":{"minimumInclusive":"0.1.0-SNAPSHOT","maximumExclusive":"1.0.0"},
                 "dependencies":[],"requiredServices":[{"serviceId":"company.orders.store","contractVersion":"1.0.0"}],
                 "nodeContributions":[{"contributionKey":"orders","nodeType":"APP.company.orders/ORDERS",
                  "entries":[{"action":"company.orders.echo","exposure":"EXTERNAL","clientAuthentication":"REQUIRED",
                   "humanAuthentication":"NOT_REQUIRED","authorization":"NOT_REQUIRED",
                   "inputSchema":{"type":"object"},"outputSchema":{"type":"object"}}]}]}
                """);
        }
        return jarPath;
    }

    private static void add(JarOutputStream jar, String name, String text) throws Exception {
        add(jar, name, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void add(JarOutputStream jar, String name, byte[] bytes) throws Exception {
        jar.putNextEntry(new JarEntry(name));
        jar.write(bytes);
        jar.closeEntry();
    }
}
