package io.framework.core.auth.authorization;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Opt-in App Manifest sandbox for isolated / developer deployments (ADR-0110).
 * Never enable in production.
 */
@ConfigurationProperties(prefix = "framework.auth.app-manifest-sandbox")
public class AppManifestSandboxProperties {
    /**
     * When true, register {@link DevSandboxAppManifestResolver} if no other
     * {@link io.framework.api.app.AppManifestResolver} bean exists.
     */
    private boolean enabled;

    /**
     * Optional JSON file path (absolute or {@code file:} / {@code classpath:}).
     * Empty → open mode (all EXTERNAL actions for any App Node).
     */
    private String manifestFile = "";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getManifestFile() {
        return manifestFile;
    }

    public void setManifestFile(String manifestFile) {
        this.manifestFile = manifestFile == null ? "" : manifestFile.trim();
    }
}
