package io.framework.core.plugin;

import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.net.URLClassLoader;
import java.io.IOException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoadedPluginTest {

    @Test
    void closeCanRetryProviderStopAfterTheFirstAttemptFails() {
        AtomicInteger stopAttempts = new AtomicInteger();
        FrameworkPluginProvider provider = new FrameworkPluginProvider() {
            @Override public String pluginId() { return "org.example.close-retry"; }
            @Override public Collection<NodeContribution> contribute(PluginContext context) { return List.of(); }
            @Override public void stop() {
                if (stopAttempts.incrementAndGet() == 1)
                    throw new IllegalStateException("transient stop failure");
            }
        };
        AtomicBoolean classLoaderClosed = new AtomicBoolean();
        URLClassLoader classLoader = new URLClassLoader(new URL[0], getClass().getClassLoader()) {
            @Override public void close() throws IOException {
                super.close();
                classLoaderClosed.set(true);
            }
        };
        LoadedPlugin loaded = new LoadedPlugin(classLoader, provider, Map.of());

        loaded.start(new PluginContext() {
            @Override public <T> T service(String serviceId, Class<T> contract) { return null; }
            @Override public Map<String, String> configuration() { return Map.of(); }
        });

        assertThatThrownBy(loaded::close).isInstanceOf(PluginLoadException.class);
        assertThat(classLoaderClosed).hasValue(false);
        loaded.close();

        assertThat(stopAttempts).hasValue(2);
        assertThat(classLoaderClosed).hasValue(true);
        assertThatCodeCloseIsIdempotent(loaded, stopAttempts);
    }

    private void assertThatCodeCloseIsIdempotent(LoadedPlugin loaded, AtomicInteger stopAttempts) {
        loaded.close();
        assertThat(stopAttempts).hasValue(2);
    }
}
