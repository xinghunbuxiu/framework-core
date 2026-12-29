package io.framework.api.plugin;

import java.time.Duration;
import java.util.Collection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Plugin-owned background executors. The platform stops admission and waits for in-flight work
 * before unregistering services or releasing the plugin classloader. Executors must not accept work
 * from another plugin and must honor interruption.
 */
public interface PluginWorker {
    Collection<ExecutorService> executors();

    default void quiesce() {
        executors().forEach(ExecutorService::shutdown);
    }

    default boolean awaitStopped(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        for (ExecutorService executor : executors()) {
            if (!executor.awaitTermination(
                    Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                executor.shutdownNow();
                return false;
            }
        }
        return true;
    }
}
