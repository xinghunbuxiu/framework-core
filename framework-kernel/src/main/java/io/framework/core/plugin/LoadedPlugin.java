package io.framework.core.plugin;

import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import java.net.URLClassLoader;
import java.util.Map;

public final class LoadedPlugin implements AutoCloseable {
    private final URLClassLoader classLoader;
    private final FrameworkPluginProvider provider;
    private final Map<String, NodeContribution> contributions;
    private final PluginArtifactStager.StagedPluginSet.Lease artifactLease;
    private final PluginApplicationFactory.PluginApplication application;
    private boolean startAttempted;
    private boolean providerStopped;
    private boolean applicationClosed;
    private boolean loaderClosed;
    private boolean leaseReleased;
    private boolean closed;

    LoadedPlugin(
            URLClassLoader classLoader,
            FrameworkPluginProvider provider,
            Map<String, NodeContribution> contributions) {
        this(classLoader, provider, contributions, null);
    }

    LoadedPlugin(
            URLClassLoader classLoader,
            FrameworkPluginProvider provider,
            Map<String, NodeContribution> contributions,
            PluginArtifactStager.StagedPluginSet.Lease artifactLease) {
        this(classLoader, provider, contributions, artifactLease, null);
    }

    LoadedPlugin(
            URLClassLoader classLoader,
            FrameworkPluginProvider provider,
            Map<String, NodeContribution> contributions,
            PluginArtifactStager.StagedPluginSet.Lease artifactLease,
            PluginApplicationFactory.PluginApplication application) {
        this.classLoader = classLoader;
        this.provider = provider;
        this.contributions = Map.copyOf(contributions);
        this.artifactLease = artifactLease;
        this.application = application;
    }

    public FrameworkPluginProvider provider() {
        return provider;
    }

    public Map<String, NodeContribution> contributions() {
        return contributions;
    }

    public void activate() {
        if (application != null) application.activate();
    }

    public synchronized void quiesce() {
        if (!applicationClosed && !closed && application != null) application.quiesce();
    }

    public synchronized boolean awaitStopped(java.time.Duration timeout)
            throws InterruptedException {
        return applicationClosed
                || closed
                || application == null
                || application.awaitStopped(timeout);
    }

    public synchronized void start(io.framework.api.plugin.PluginContext context) {
        if (closed) throw new IllegalStateException("Plugin is closed");
        if (startAttempted)
            throw new IllegalStateException("Plugin start has already been attempted");
        startAttempted = true;
        provider.start(context);
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        RuntimeException failure = null;
        if (startAttempted && !providerStopped) {
            try {
                provider.stop();
                providerStopped = true;
            } catch (RuntimeException e) {
                failure = new PluginLoadException("Plugin stop failed: " + provider.pluginId(), e);
            } catch (LinkageError e) {
                failure =
                        new PluginLoadException(
                                "Plugin stop linkage failed: " + provider.pluginId(), e);
            }
        }
        // A failed stop may still own resources; retain the loader and lease for a retry.
        if (failure != null) throw failure;
        if (!applicationClosed && application != null) {
            application.close();
            applicationClosed = true;
        }
        if (!loaderClosed) {
            try {
                classLoader.close();
                loaderClosed = true;
            } catch (java.io.IOException e) {
                throw new PluginLoadException("Cannot close plugin classloader", e);
            }
        }
        if (!leaseReleased && artifactLease != null) {
            artifactLease.close();
            leaseReleased = true;
        }
        closed = true;
    }
}
