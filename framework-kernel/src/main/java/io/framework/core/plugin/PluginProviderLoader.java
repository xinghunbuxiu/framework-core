package io.framework.core.plugin;

import io.framework.api.plugin.FrameworkPluginProvider;
import io.framework.api.plugin.NodeContribution;
import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;

public final class PluginProviderLoader {
    public LoadedPlugin load(PluginArtifact artifact, PluginContext context) {
        return load(artifact, context, null);
    }

    LoadedPlugin load(
            PluginArtifact artifact,
            PluginContext context,
            PluginArtifactStager.StagedPluginSet.Lease artifactLease) {
        if (artifact == null) throw new IllegalArgumentException("Plugin artifact is required");
        if (context == null) throw new IllegalArgumentException("Plugin context is required");

        URLClassLoader classLoader = null;
        PluginApplicationFactory.PluginApplication application = null;
        try {
            verifyArtifactIntegrity(artifact);
            classLoader = createClassLoader(artifact);
            FrameworkPluginProvider provider = findProvider(artifact, classLoader);
            validateProviderIdentity(artifact, provider, classLoader);
            if (context instanceof ManifestBoundPluginContext managed) {
                application =
                        managed.initializeRuntime(classLoader, provider.runtimeConfiguration());
            } else if (!provider.runtimeConfiguration().isEmpty()) {
                throw new PluginLoadException(
                        "Self-contained plugins require a managed runtime context");
            }
            Map<String, NodeContribution> contributions =
                    collectContributions(artifact, provider, context);
            validateContributions(artifact.manifest(), contributions);
            return new LoadedPlugin(
                    classLoader, provider, contributions, artifactLease, application);
        } catch (PluginLoadException e) {
            if (application != null) closeApplication(application, e);
            if (classLoader != null) closeAfterFailure(classLoader, e);
            releaseAfterFailure(artifactLease, e);
            throw e;
        } catch (RuntimeException | LinkageError | ServiceConfigurationError e) {
            PluginLoadException failure =
                    new PluginLoadException(
                            "Cannot load plugin provider for " + artifact.manifest().pluginId(), e);
            if (application != null) closeApplication(application, failure);
            if (classLoader != null) closeAfterFailure(classLoader, failure);
            releaseAfterFailure(artifactLease, failure);
            throw failure;
        }
    }

    private void verifyArtifactIntegrity(PluginArtifact artifact) {
        if (artifact.path() == null || !Files.isRegularFile(artifact.path()))
            throw new PluginLoadException("Plugin artifact is not a regular file");
        if (artifact.sha256() == null || !artifact.sha256().matches("[0-9a-f]{64}"))
            throw new PluginLoadException("Scanned plugin SHA-256 is invalid");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(artifact.path())) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!MessageDigest.isEqual(
                    artifact.sha256().getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                    actual.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
                throw new PluginLoadException("Plugin artifact changed after scanning");
            }
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new PluginLoadException("Cannot verify plugin artifact integrity", e);
        }
    }

    private URLClassLoader createClassLoader(PluginArtifact artifact) {
        try {
            URL artifactUrl = artifact.path().toUri().toURL();
            return new PluginClassLoader(
                    new URL[] {artifactUrl}, FrameworkPluginProvider.class.getClassLoader());
        } catch (java.net.MalformedURLException e) {
            throw new PluginLoadException("Invalid plugin artifact path", e);
        }
    }

    private FrameworkPluginProvider findProvider(PluginArtifact artifact, ClassLoader classLoader) {
        var providers =
                ServiceLoader.load(FrameworkPluginProvider.class, classLoader).stream()
                        .filter(provider -> provider.type().getClassLoader() == classLoader)
                        .toList();
        if (providers.isEmpty())
            throw new PluginLoadException(
                    "Plugin provider is missing: " + artifact.manifest().pluginId());
        FrameworkPluginProvider provider = providers.get(0).get();
        if (providers.size() != 1)
            throw new PluginLoadException(
                    "Plugin must expose exactly one provider: " + artifact.manifest().pluginId());
        if (!provider.getClass().getName().equals(artifact.providerClass()))
            throw new PluginLoadException(
                    "Loaded provider does not match scanned provider metadata");
        return provider;
    }

    private void validateProviderIdentity(
            PluginArtifact artifact, FrameworkPluginProvider provider, ClassLoader classLoader) {
        if (provider.getClass().getClassLoader() != classLoader)
            throw new PluginLoadException(
                    "Plugin provider was not loaded from its isolated classloader");
        if (!artifact.manifest().pluginId().equals(provider.pluginId()))
            throw new PluginLoadException("Provider pluginId does not match plugin manifest");
    }

    private Map<String, NodeContribution> collectContributions(
            PluginArtifact artifact, FrameworkPluginProvider provider, PluginContext context) {
        var supplied = provider.contribute(context);
        if (supplied == null)
            throw new PluginLoadException(
                    "Plugin returned null contributions: " + artifact.manifest().pluginId());
        Map<String, NodeContribution> contributions = new HashMap<>();
        for (NodeContribution contribution : supplied) {
            if (contribution == null)
                throw new PluginLoadException("Plugin returned a null Node contribution");
            if (contributions.putIfAbsent(contribution.contributionKey(), contribution) != null)
                throw new PluginLoadException(
                        "Plugin returned duplicate contributionKey: "
                                + contribution.contributionKey());
        }
        return Map.copyOf(contributions);
    }

    private void validateContributions(
            PluginManifest manifest, Map<String, NodeContribution> supplied) {
        Map<String, PluginManifest.NodeContributionDescriptor> declared = new HashMap<>();
        for (PluginManifest.NodeContributionDescriptor descriptor : manifest.nodeContributions()) {
            if (declared.putIfAbsent(descriptor.contributionKey(), descriptor) != null)
                throw new PluginLoadException(
                        "Manifest contains duplicate contributionKey: "
                                + descriptor.contributionKey());
        }
        if (!declared.keySet().equals(supplied.keySet()))
            throw new PluginLoadException(
                    "Provider Node contributions do not match plugin manifest");

        for (var declaration : declared.entrySet()) {
            Set<String> declaredActions = new HashSet<>();
            for (var entry : declaration.getValue().entries()) {
                if (!declaredActions.add(entry.action()))
                    throw new PluginLoadException(
                            "Manifest contains duplicate action: " + entry.action());
            }
            Set<String> suppliedActions = supplied.get(declaration.getKey()).handlers().keySet();
            if (!declaredActions.equals(suppliedActions))
                throw new PluginLoadException(
                        "Provider handlers do not match declared actions for contribution: "
                                + declaration.getKey());
        }
    }

    private void releaseAfterFailure(
            PluginArtifactStager.StagedPluginSet.Lease lease, RuntimeException failure) {
        if (lease == null) return;
        try {
            lease.close();
        } catch (RuntimeException releaseFailure) {
            failure.addSuppressed(releaseFailure);
        }
    }

    private void closeAfterFailure(URLClassLoader classLoader, RuntimeException failure) {
        try {
            classLoader.close();
        } catch (java.io.IOException closeFailure) {
            failure.addSuppressed(closeFailure);
        }
    }

    private void closeApplication(
            PluginApplicationFactory.PluginApplication application, RuntimeException failure) {
        try {
            application.close();
        } catch (RuntimeException cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    /**
     * Plugin-private classes win over test/deployment copies; platform types remain parent-owned.
     */
    private static final class PluginClassLoader extends URLClassLoader {
        private PluginClassLoader(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("java.")
                    || name.startsWith("javax.")
                    || name.startsWith("jakarta.")
                    || name.startsWith("org.springframework.")
                    || name.startsWith("org.jooq.")
                    || name.startsWith("org.slf4j.")
                    || name.startsWith("com.fasterxml.")
                    || name.startsWith("io.framework.api.")
                    || name.startsWith("io.framework.core.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    try {
                        loaded = findClass(name);
                    } catch (ClassNotFoundException absent) {
                        // A generated proxy must share its target's loader. Falling back here
                        // can reuse a same-named parent proxy for a different plugin generation.
                        int generatedSuffix = name.indexOf("$$");
                        if (generatedSuffix > 0
                                && findResource(
                                                name.substring(0, generatedSuffix).replace('.', '/')
                                                        + ".class")
                                        != null) {
                            throw absent;
                        }
                        loaded = super.loadClass(name, false);
                    }
                }
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }
    }
}
