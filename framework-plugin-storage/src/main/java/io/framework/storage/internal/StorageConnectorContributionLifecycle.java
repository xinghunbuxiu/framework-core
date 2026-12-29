package io.framework.storage.internal;

import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import io.framework.api.plugin.PluginLifecycle;
import io.framework.api.plugin.PluginRuntimeAccess;
import org.springframework.stereotype.Component;

/** Storage contributes its own connector through the public Integration contract. */
@Component
public final class StorageConnectorContributionLifecycle implements PluginLifecycle {
    private static final String OWNER = "io.framework.storage";
    private final PluginRuntimeAccess services;

    public StorageConnectorContributionLifecycle(PluginRuntimeAccess services) {
        this.services = services;
    }

    @Override
    public void registerForOwner(String pluginId) {
        if (!OWNER.equals(pluginId)) return;
        IntegrationConnectorCatalogAccess catalog = catalog();
        if (catalog != null)
            catalog.register(OWNER, "s3.compatible", "S3 Compatible Object Storage");
    }

    @Override
    public void unregisterForOwner(String pluginId) {
        if (!OWNER.equals(pluginId)) return;
        IntegrationConnectorCatalogAccess catalog = catalog();
        if (catalog != null) catalog.unregisterByPlugin(OWNER);
    }

    private IntegrationConnectorCatalogAccess catalog() {
        return services.resolve(
                        "framework.integration.connector-catalog",
                        "1.0.0",
                        IntegrationConnectorCatalogAccess.class)
                .orElse(null);
    }
}
