package io.framework.core.auth.authorization;

/**
 * @deprecated Use {@link DevSandboxAppManifestResolverConfiguration} via
 * {@code framework.auth.app-manifest-sandbox.enabled} (ADR-0110).
 * Legacy flag {@code framework.auth.test-app-manifest-resolver.enabled} still works.
 */
@Deprecated(since = "ADR-0110", forRemoval = false)
public final class TestDeploymentAppManifestResolverConfiguration {
    private TestDeploymentAppManifestResolverConfiguration() {}
}
