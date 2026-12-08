package io.framework.core.plugin;

import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import java.net.URLClassLoader;
import java.util.Map;

public final class LoadedPlugin implements AutoCloseable {
    private final URLClassLoader classLoader;
    private final FrameworkPluginProvider provider;
    private final Map<String, NodeContribution> contributions;
    private boolean startAttempted;
    private boolean closed;

    LoadedPlugin(URLClassLoader classLoader, FrameworkPluginProvider provider,
                 Map<String, NodeContribution> contributions) {
        this.classLoader = classLoader;
        this.provider = provider;
        this.contributions = Map.copyOf(contributions);
    }

    public FrameworkPluginProvider provider() {
        return provider;
    }

    public Map<String, NodeContribution> contributions() {
        return contributions;
    }

    public synchronized void start(io.framework.api.plugin.PluginContext context) {
        if (closed) throw new IllegalStateException("Plugin is closed");
        if (startAttempted) throw new IllegalStateException("Plugin start has already been attempted");
        startAttempted = true;
        provider.start(context);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        RuntimeException failure = null;
        if (startAttempted) {
            try {
                provider.stop();
            } catch (RuntimeException e) {
                failure = new PluginLoadException("Plugin stop failed: " + provider.pluginId(), e);
            } catch (LinkageError e) {
                failure = new PluginLoadException("Plugin stop linkage failed: " + provider.pluginId(), e);
            }
        }
        try {
            classLoader.close();
        } catch (java.io.IOException e) {
            if (failure == null) failure = new PluginLoadException("Cannot close plugin classloader", e);
            else failure.addSuppressed(e);
        } finally {
            closed = true;
        }
        if (failure != null) throw failure;
    }
}
