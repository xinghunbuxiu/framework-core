package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.*;

import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginServiceBridgeTest {
    @TempDir Path directory;

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void copiesRecordsCollectionsAndOptionalAcrossIndependentLoadersAndPreservesFailures()
            throws Exception {
        Path source = directory.resolve("Orders.java");
        Files.writeString(
                source,
                """
            package company;
            import java.util.*;
            import java.time.Instant;
            public interface Orders {
                record Item(String id, Instant created) {}
                List<Item> echo(List<Item> items);
                Optional<Item> first(List<Item> items);
                void fail();
                class Store implements Orders {
                    public List<Item> echo(List<Item> items) { return List.copyOf(items); }
                    public Optional<Item> first(List<Item> items) { return items.stream().findFirst(); }
                    public void fail() { throw new IllegalStateException("business failure"); }
                }
            }
            """);
        assertThat(
                        ToolProvider.getSystemJavaCompiler()
                                .run(
                                        null,
                                        null,
                                        null,
                                        "-d",
                                        directory.toString(),
                                        source.toString()))
                .isZero();
        var url = directory.toUri().toURL();
        try (URLClassLoader producer = new URLClassLoader(new java.net.URL[] {url}, null);
                URLClassLoader consumer = new URLClassLoader(new java.net.URL[] {url}, null)) {
            Class exported = producer.loadClass("company.Orders");
            Class requested = consumer.loadClass("company.Orders");
            Object store =
                    producer.loadClass("company.Orders$Store").getConstructor().newInstance();
            PluginServiceRegistry registry = new PluginServiceRegistry();
            registry.register("company.orders", "1.0.0", exported, store);
            Object bridge = registry.resolve("company.orders", "1.0.0", requested).orElseThrow();
            Class<?> item = consumer.loadClass("company.Orders$Item");
            Object input =
                    item.getConstructor(String.class, java.time.Instant.class)
                            .newInstance(
                                    "order-1", java.time.Instant.parse("2026-01-01T00:00:00Z"));
            var echo = requested.getMethod("echo", List.class);
            var first = requested.getMethod("first", List.class);
            assertThat(echo.invoke(bridge, List.of(input))).isEqualTo(List.of(input));
            assertThat((Optional<?>) first.invoke(bridge, List.of())).isEmpty();
            assertThat(((Optional<?>) first.invoke(bridge, List.of(input))).orElseThrow())
                    .isEqualTo(input);
            var pool = Executors.newFixedThreadPool(4);
            try {
                var calls =
                        java.util.stream.IntStream.range(0, 24)
                                .mapToObj(
                                        index ->
                                                (java.util.concurrent.Callable<Object>)
                                                        () -> echo.invoke(bridge, List.of(input)))
                                .toList();
                for (var result : pool.invokeAll(calls))
                    assertThat(result.get()).isEqualTo(List.of(input));
            } finally {
                pool.shutdownNow();
            }
            assertThatThrownBy(() -> requested.getMethod("fail").invoke(bridge))
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasRootCauseMessage("business failure");
            assertThat(registry.resolve("company.orders", "2.0.0", requested)).isEmpty();
            registry.unregister("company.orders", "1.0.0");
            assertThat(registry.resolve("company.orders", "1.0.0", requested)).isEmpty();
        }
    }
}
