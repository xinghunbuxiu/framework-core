package io.framework.storage.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.framework.api.storage.StorageObjectAccess;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Live S3-compatible acceptance for {@link S3CompatibleBlobStore} (ADR-0161). CI uses Adobe S3Mock
 * (pull-reliable); MinIO/RustFS share the same path-style client.
 */
@Testcontainers(disabledWithoutDocker = true)
class S3CompatibleBlobStoreMinioTest {
    private static final String ACCESS = "accessKey1";
    private static final String SECRET = "verySecretKey1";
    private static final String BUCKET = "framework-live";

    @Container
    @SuppressWarnings("resource")
    static final GenericContainer<?> S3 =
            new GenericContainer<>(DockerImageName.parse("adobe/s3mock:3.12.0"))
                    .withEnv("initialBuckets", BUCKET)
                    .withExposedPorts(9090);

    private static StorageObjectAccess.S3Credentials credentials;
    private static StorageObjectAccess.Provider provider;

    @BeforeAll
    static void prepareProvider() {
        String endpoint = "http://" + S3.getHost() + ":" + S3.getMappedPort(9090);
        credentials = new StorageObjectAccess.S3Credentials(ACCESS, SECRET);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        provider =
                new StorageObjectAccess.Provider(
                        "storage.s3mock.live",
                        "S3Mock live",
                        StorageCodes.TYPE_S3,
                        endpoint,
                        "us-east-1",
                        BUCKET,
                        "apps/demo.app/",
                        null,
                        null,
                        null,
                        "demo.app",
                        false,
                        "ACTIVE",
                        1L,
                        now,
                        now);
    }

    @Test
    void putGetDeleteRoundTrip() {
        String key = "apps/demo.app/live/round-trip.bin";
        byte[] payload = "s3-live-ok".getBytes(StandardCharsets.UTF_8);
        S3CompatibleBlobStore.put(provider, credentials, key, "text/plain", payload);
        assertThat(S3CompatibleBlobStore.get(provider, credentials, key)).isEqualTo(payload);
        S3CompatibleBlobStore.delete(provider, credentials, key);
    }

    @Test
    void presignPutAndGetUrlsAreReachable() throws Exception {
        String key = "apps/demo.app/live/presign.bin";
        byte[] payload = "presigned".getBytes(StandardCharsets.UTF_8);
        String putUrl =
                S3CompatibleBlobStore.presignPut(provider, credentials, key, "text/plain", 120);
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<String> put =
                http.send(
                        HttpRequest.newBuilder(URI.create(putUrl))
                                .header("Content-Type", "text/plain")
                                .PUT(HttpRequest.BodyPublishers.ofByteArray(payload))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertThat(put.statusCode()).isBetween(200, 299);

        String getUrl = S3CompatibleBlobStore.presignGet(provider, credentials, key, 120);
        HttpResponse<byte[]> get =
                http.send(
                        HttpRequest.newBuilder(URI.create(getUrl)).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
        assertThat(get.statusCode()).isBetween(200, 299);
        assertThat(get.body()).isEqualTo(payload);
        S3CompatibleBlobStore.delete(provider, credentials, key);
    }
}
