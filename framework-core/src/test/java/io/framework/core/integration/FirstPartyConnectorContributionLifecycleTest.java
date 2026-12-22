package io.framework.core.integration;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FirstPartyConnectorContributionLifecycleTest {

    @Test
    void registersAndUnregistersFirstPartyConnectorsOnOwnerLifecycle() {
        IntegrationConnectorCatalogService catalog = new IntegrationConnectorCatalogService();
        FirstPartyConnectorContributionLifecycle lifecycle =
            new FirstPartyConnectorContributionLifecycle(catalog);

        lifecycle.registerForOwner(FirstPartyConnectorContributionLifecycle.INTEGRATION_PLUGIN_ID);
        lifecycle.registerForOwner(FirstPartyConnectorContributionLifecycle.STORAGE_PLUGIN_ID);
        lifecycle.registerForOwner("org.example.other");

        assertThat(catalog.list()).extracting(item -> item.connectorId())
            .containsExactly(
                FirstPartyConnectorContributionLifecycle.CONNECTOR_HTTP_REST,
                FirstPartyConnectorContributionLifecycle.CONNECTOR_S3_COMPATIBLE);
        assertThat(catalog.find(FirstPartyConnectorContributionLifecycle.CONNECTOR_HTTP_REST))
            .get()
            .extracting(item -> item.contributingPluginId())
            .isEqualTo(FirstPartyConnectorContributionLifecycle.INTEGRATION_PLUGIN_ID);

        lifecycle.unregisterForOwner(FirstPartyConnectorContributionLifecycle.STORAGE_PLUGIN_ID);
        assertThat(catalog.isRegistered(FirstPartyConnectorContributionLifecycle.CONNECTOR_S3_COMPATIBLE))
            .isFalse();
        assertThat(catalog.isRegistered(FirstPartyConnectorContributionLifecycle.CONNECTOR_HTTP_REST))
            .isTrue();

        lifecycle.unregisterForOwner(FirstPartyConnectorContributionLifecycle.INTEGRATION_PLUGIN_ID);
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
