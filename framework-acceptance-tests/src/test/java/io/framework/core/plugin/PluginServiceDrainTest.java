package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.*;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class PluginServiceDrainTest {
    public interface SlowService {
        String call();
    }

    @Test
    void blocksStaleReferencesAndRetainsInFlightCallsUntilTheyDrain() throws Exception {
        PluginServiceRegistry registry = new PluginServiceRegistry();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        registry.register(
                "company.slow",
                "1.0.0",
                SlowService.class,
                () -> {
                    entered.countDown();
                    try {
                        if (!release.await(5, TimeUnit.SECONDS))
                            throw new IllegalStateException("test release timeout");
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                    return "completed";
                });
        SlowService cached =
                registry.resolve("company.slow", "1.0.0", SlowService.class).orElseThrow();
        var pool = Executors.newSingleThreadExecutor();
        try {
            var admitted = pool.submit(cached::call);
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(registry.awaitDrained("company.slow", "1.0.0", Duration.ZERO)).isFalse();
            assertThat(registry.resolve("company.slow", "1.0.0", SlowService.class)).isEmpty();
            assertThatThrownBy(cached::call)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("stopping");
            assertThatThrownBy(() -> registry.unregister("company.slow", "1.0.0"))
                    .hasMessageContaining("not drained");
            release.countDown();
            assertThat(admitted.get(5, TimeUnit.SECONDS)).isEqualTo("completed");
            assertThat(registry.awaitDrained("company.slow", "1.0.0", Duration.ofSeconds(1)))
                    .isTrue();
            registry.unregister("company.slow", "1.0.0");
            assertThatThrownBy(cached::call).isInstanceOf(IllegalStateException.class);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
