package io.framework.storage.internal;

import io.framework.api.storage.StorageObjectAccess;
import java.net.URI;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/** S3 兼容后端（RustFS / MinIO / 通用 S3）。凭证由调用方传入，Host 不读 Secret。 */
final class S3CompatibleBlobStore {
    private S3CompatibleBlobStore() {}

    static void put(
            StorageObjectAccess.Provider provider,
            StorageObjectAccess.S3Credentials credentials,
            String storageKey,
            String contentType,
            byte[] content) {
        try (S3Client client = client(provider, credentials)) {
            client.putObject(
                    PutObjectRequest.builder()
                            .bucket(requireBucket(provider))
                            .key(storageKey)
                            .contentType(contentType)
                            .build(),
                    RequestBody.fromBytes(content));
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "S3 put failed: " + exception.getMessage(), exception);
        }
    }

    static byte[] get(
            StorageObjectAccess.Provider provider,
            StorageObjectAccess.S3Credentials credentials,
            String storageKey) {
        try (S3Client client = client(provider, credentials)) {
            return client.getObjectAsBytes(
                            GetObjectRequest.builder()
                                    .bucket(requireBucket(provider))
                                    .key(storageKey)
                                    .build())
                    .asByteArray();
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "S3 get failed: " + exception.getMessage(), exception);
        }
    }

    static void delete(
            StorageObjectAccess.Provider provider,
            StorageObjectAccess.S3Credentials credentials,
            String storageKey) {
        try (S3Client client = client(provider, credentials)) {
            client.deleteObject(
                    DeleteObjectRequest.builder()
                            .bucket(requireBucket(provider))
                            .key(storageKey)
                            .build());
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "S3 delete failed: " + exception.getMessage(),
                    exception);
        }
    }

    static String presignPut(
            StorageObjectAccess.Provider provider,
            StorageObjectAccess.S3Credentials credentials,
            String storageKey,
            String contentType,
            int expireSeconds) {
        try (S3Presigner presigner = presigner(provider, credentials)) {
            PutObjectRequest objectRequest =
                    PutObjectRequest.builder()
                            .bucket(requireBucket(provider))
                            .key(storageKey)
                            .contentType(contentType)
                            .build();
            return presigner
                    .presignPutObject(
                            PutObjectPresignRequest.builder()
                                    .signatureDuration(Duration.ofSeconds(expireSeconds))
                                    .putObjectRequest(objectRequest)
                                    .build())
                    .url()
                    .toString();
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "S3 presign put failed: " + exception.getMessage(),
                    exception);
        }
    }

    static String presignGet(
            StorageObjectAccess.Provider provider,
            StorageObjectAccess.S3Credentials credentials,
            String storageKey,
            int expireSeconds) {
        try (S3Presigner presigner = presigner(provider, credentials)) {
            GetObjectRequest objectRequest =
                    GetObjectRequest.builder()
                            .bucket(requireBucket(provider))
                            .key(storageKey)
                            .build();
            return presigner
                    .presignGetObject(
                            GetObjectPresignRequest.builder()
                                    .signatureDuration(Duration.ofSeconds(expireSeconds))
                                    .getObjectRequest(objectRequest)
                                    .build())
                    .url()
                    .toString();
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "S3 presign get failed: " + exception.getMessage(),
                    exception);
        }
    }

    private static S3Client client(
            StorageObjectAccess.Provider provider, StorageObjectAccess.S3Credentials credentials) {
        requireCredentials(credentials);
        return S3Client.builder()
                .endpointOverride(URI.create(requireEndpoint(provider)))
                .region(Region.of(regionOrDefault(provider)))
                .credentialsProvider(
                        StaticCredentialsProvider.create(
                                AwsBasicCredentials.create(
                                        credentials.accessKey(), credentials.secretKey())))
                .forcePathStyle(true)
                .build();
    }

    private static S3Presigner presigner(
            StorageObjectAccess.Provider provider, StorageObjectAccess.S3Credentials credentials) {
        requireCredentials(credentials);
        return S3Presigner.builder()
                .endpointOverride(URI.create(requireEndpoint(provider)))
                .region(Region.of(regionOrDefault(provider)))
                .credentialsProvider(
                        StaticCredentialsProvider.create(
                                AwsBasicCredentials.create(
                                        credentials.accessKey(), credentials.secretKey())))
                .serviceConfiguration(
                        S3Configuration.builder().pathStyleAccessEnabled(true).build())
                .build();
    }

    private static void requireCredentials(StorageObjectAccess.S3Credentials credentials) {
        if (credentials == null
                || credentials.accessKey() == null
                || credentials.accessKey().isBlank()
                || credentials.secretKey() == null
                || credentials.secretKey().isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "S3 credentials are required");
    }

    private static String requireEndpoint(StorageObjectAccess.Provider provider) {
        if (provider.endpoint() == null || provider.endpoint().isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "provider endpoint is required");
        return provider.endpoint().trim();
    }

    private static String requireBucket(StorageObjectAccess.Provider provider) {
        if (provider.bucketName() == null || provider.bucketName().isBlank())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "provider bucketName is required");
        return provider.bucketName().trim();
    }

    private static String regionOrDefault(StorageObjectAccess.Provider provider) {
        if (provider.region() == null || provider.region().isBlank()) return "us-east-1";
        return provider.region().trim();
    }
}
