package io.framework.core.storage;

import io.framework.api.storage.StorageObjectAccess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Live MinIO acceptance for {@link S3CompatibleBlobStore} (ADR-0161).
 * RustFS uses the same S3-compatible path; one MinIO container proves the Host blob store.
 */
@Testcontainers(disabledWithoutDocker = true)
class S3CompatibleBlobStoreMinioTest {
    private static final String ACCESS = "minioadmin";
    private static final String SECRET = "minioadmin";
    private static final String BUCKET = "framework-live";

    @Container
    @SuppressWarnings("resource")
    static final GenericContainer<?> MINIO = new GenericContainer<>(
            DockerImageName.parse("minio/minio:RELEASE.2024-12-18T13-15-44Z"))
        .withEnv("MINIO_ROOT_USER", ACCESS)
        .withEnv("MINIO_ROOT_PASSWORD", SECRET)
        .withCommand("server", "/data", "--console-address", ":9001")
        .withExposedPorts(9000);

    private static String endpoint;
    private static StorageObjectAccess.S3Credentials credentials;
    private static StorageObjectAccess.Provider provider;

    @BeforeAll
    static void prepareBucket() {
        endpoint = "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000);
        credentials = new StorageObjectAccess.S3Credentials(ACCESS, SECRET);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        provider = new StorageObjectAccess.Provider(
            "storage.minio.live", "MinIO live", StorageCodes.TYPE_S3,
            endpoint, "us-east-1", BUCKET, "apps/demo.app/", null, null, null,
            "demo.app", false, "ACTIVE", 1L, now, now);
        try (S3Client client = S3Client.builder()
            .endpointOverride(URI.create(endpoint))
            .region(Region.US_EAST_1)
            .credentialsProvider(StaticCredentialsProvider.create(
                AwsBasicCredentials.create(ACCESS, SECRET)))
            .forcePathStyle(true)
            .build()) {
            client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
        }
    }

    @Test
    void putGetDeleteRoundTrip() {
        String key = "apps/demo.app/live/round-trip.bin";
        byte[] payload = "minio-live-ok".getBytes(StandardCharsets.UTF_8);
        S3CompatibleBlobStore.put(provider, credentials, key, "text/plain", payload);
        assertThat(S3CompatibleBlobStore.get(provider, credentials, key)).isEqualTo(payload);
        S3CompatibleBlobStore.delete(provider, credentials, key);
    }

    @Test
    void presignPutAndGetUrlsAreReachable() throws Exception {
        String key = "apps/demo.app/live/presign.bin";
        byte[] payload = "presigned".getBytes(StandardCharsets.UTF_8);
        String putUrl = S3CompatibleBlobStore.presignPut(provider, credentials, key, "text/plain", 120);
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<String> put = http.send(
            HttpRequest.newBuilder(URI.create(putUrl))
                .header("Content-Type", "text/plain")
                .PUT(HttpRequest.BodyPublishers.ofByteArray(payload))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(put.statusCode()).isBetween(200, 299);

        String getUrl = S3CompatibleBlobStore.presignGet(provider, credentials, key, 120);
        HttpResponse<byte[]> get = http.send(
            HttpRequest.newBuilder(URI.create(getUrl)).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
        assertThat(get.statusCode()).isBetween(200, 299);
        assertThat(get.body()).isEqualTo(payload);
        S3CompatibleBlobStore.delete(provider, credentials, key);
    }
}
