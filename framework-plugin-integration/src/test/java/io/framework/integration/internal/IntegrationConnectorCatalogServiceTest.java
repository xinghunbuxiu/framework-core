package io.framework.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class IntegrationConnectorCatalogServiceTest {

    @Test
    void registersListsAndUnregistersByPluginWithoutRestart() {
        IntegrationConnectorCatalogService catalog = new IntegrationConnectorCatalogService();
        catalog.register("io.framework.integration", "http.rest", "HTTP REST");
        catalog.register("io.framework.storage", "s3.compatible", "S3 Compatible");

        assertThat(catalog.list())
                .extracting(t -> t.connectorId())
                .containsExactly("http.rest", "s3.compatible");
        assertThat(catalog.find("s3.compatible"))
                .isPresent()
                .get()
                .extracting(t -> t.contributingPluginId())
                .isEqualTo("io.framework.storage");

        catalog.unregisterByPlugin("io.framework.storage");
        assertThat(catalog.isRegistered("s3.compatible")).isFalse();
        assertThat(catalog.isRegistered("http.rest")).isTrue();
    }

    @Test
    void rejectsCrossPluginConnectorIdTakeover() {
        IntegrationConnectorCatalogService catalog = new IntegrationConnectorCatalogService();
        catalog.register("io.framework.integration", "http.rest", "HTTP REST");
        assertThatThrownBy(() -> catalog.register("io.other.plugin", "http.rest", "Hijack"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("already contributed");
    }

    @Test
    void samePluginMayRefreshDisplayName() {
        IntegrationConnectorCatalogService catalog = new IntegrationConnectorCatalogService();
        catalog.register("io.framework.storage", "s3.compatible", "S3");
        catalog.register("io.framework.storage", "s3.compatible", "S3 Compatible Object Storage");
        assertThat(catalog.find("s3.compatible"))
                .get()
                .extracting(t -> t.displayName())
                .isEqualTo("S3 Compatible Object Storage");
    }
}
