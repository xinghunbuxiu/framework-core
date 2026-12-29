package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import io.framework.api.integration.IntegrationConnectorCatalogAccess;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.integration.internal.FirstPartyConnectorContributionLifecycle;
import io.framework.integration.internal.IntegrationConnectorCatalogService;
import io.framework.storage.internal.StorageConnectorContributionLifecycle;
import org.junit.jupiter.api.Test;

class ConnectorHostCompositionTest {

    @Test
    void registersAndUnregistersFirstPartyConnectorsOnOwnerLifecycle() {
        IntegrationConnectorCatalogService catalog = new IntegrationConnectorCatalogService();
        FirstPartyConnectorContributionLifecycle lifecycle =
                new FirstPartyConnectorContributionLifecycle(catalog);

        var services = mock(PluginRuntimeAccess.class);
        when(services.resolve(
                        "framework.integration.connector-catalog",
                        "1.0.0",
                        IntegrationConnectorCatalogAccess.class))
                .thenReturn(java.util.Optional.of(catalog));
        var storageLifecycle = new StorageConnectorContributionLifecycle(services);

        lifecycle.registerForOwner(FirstPartyConnectorContributionLifecycle.INTEGRATION_PLUGIN_ID);
        storageLifecycle.registerForOwner("io.framework.storage");
        lifecycle.registerForOwner("org.example.other");

        assertThat(catalog.list())
                .extracting(item -> item.connectorId())
                .containsExactly(
                        FirstPartyConnectorContributionLifecycle.CONNECTOR_HTTP_REST,
                        FirstPartyConnectorContributionLifecycle.CONNECTOR_S3_COMPATIBLE);
        assertThat(catalog.find(FirstPartyConnectorContributionLifecycle.CONNECTOR_HTTP_REST))
                .get()
                .extracting(item -> item.contributingPluginId())
                .isEqualTo(FirstPartyConnectorContributionLifecycle.INTEGRATION_PLUGIN_ID);

        storageLifecycle.unregisterForOwner("io.framework.storage");
        assertThat(
                        catalog.isRegistered(
                                FirstPartyConnectorContributionLifecycle.CONNECTOR_S3_COMPATIBLE))
                .isFalse();
        assertThat(
                        catalog.isRegistered(
                                FirstPartyConnectorContributionLifecycle.CONNECTOR_HTTP_REST))
                .isTrue();

        lifecycle.unregisterForOwner(
                FirstPartyConnectorContributionLifecycle.INTEGRATION_PLUGIN_ID);
        assertThat(catalog.list()).isEmpty();
    }

    @Test
    void registerIsIdempotentForSameOwner() {
        IntegrationConnectorCatalogService catalog = new IntegrationConnectorCatalogService();
        FirstPartyConnectorContributionLifecycle lifecycle =
                new FirstPartyConnectorContributionLifecycle(catalog);

        lifecycle.registerForOwner(FirstPartyConnectorContributionLifecycle.INTEGRATION_PLUGIN_ID);
        lifecycle.registerForOwner(FirstPartyConnectorContributionLifecycle.INTEGRATION_PLUGIN_ID);

        assertThat(catalog.list()).hasSize(1);
    }
}
