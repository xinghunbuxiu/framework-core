package io.framework.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.framework.api.integration.IntegrationConnectionAccess;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class IntegrationConnectionLookupServiceTest {

    @Test
    void mapsActiveConnectionToSnapshot() {
        IntegrationConnectionService connections = mock(IntegrationConnectionService.class);
        OffsetDateTime now = OffsetDateTime.now();
        when(connections.findActive("conn.minio"))
                .thenReturn(
                        Optional.of(
                                new IntegrationConnectionAccess.Connection(
                                        "conn.minio",
                                        FirstPartyConnectorContributionLifecycle
                                                .CONNECTOR_S3_COMPATIBLE,
                                        "MinIO",
                                        "secret:minio",
                                        "demo.app",
                                        "{\"endpoint\":\"http://127.0.0.1:9000\"}",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));
        when(connections.findActive("conn.minio", "demo.app"))
                .thenReturn(
                        Optional.of(
                                new IntegrationConnectionAccess.Connection(
                                        "conn.minio",
                                        FirstPartyConnectorContributionLifecycle
                                                .CONNECTOR_S3_COMPATIBLE,
                                        "MinIO",
                                        "secret:minio",
                                        "demo.app",
                                        "{\"endpoint\":\"http://127.0.0.1:9000\"}",
                                        "ACTIVE",
                                        1L,
                                        now,
                                        now)));

        IntegrationConnectionLookupService lookup =
                new IntegrationConnectionLookupService(connections);
        assertThat(lookup.findActive("conn.minio"))
                .get()
                .satisfies(
                        snapshot -> {
                            assertThat(snapshot.connectionId()).isEqualTo("conn.minio");
                            assertThat(snapshot.connectorId())
                                    .isEqualTo(
                                            FirstPartyConnectorContributionLifecycle
                                                    .CONNECTOR_S3_COMPATIBLE);
                            assertThat(snapshot.secretRef()).isEqualTo("secret:minio");
                            assertThat(snapshot.configJson()).contains("endpoint");
                        });
        assertThat(lookup.findActive("conn.minio", "demo.app"))
                .get()
                .satisfies(snapshot -> assertThat(snapshot.ownerAppCode()).isEqualTo("demo.app"));
        assertThat(lookup.findActive("missing")).isEmpty();
        assertThat(lookup.findActive("conn.minio", "other.app")).isEmpty();
    }
}
