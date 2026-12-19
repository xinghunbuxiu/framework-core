package io.framework.api.storage;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 对象与存储后端目录。Gate 响应不含对象字节与密钥明文。
 *
 * <p>服务标识：{@code framework.storage.object} / {@code 1.0.0}（ADR-0039/0041）。
 */
public interface StorageObjectAccess {

    String TYPE_LOCAL = "LOCAL";
    String TYPE_S3 = "S3";

    record Provider(
        String providerId,
        String displayName,
        String providerType,
        String endpoint,
        String region,
        String bucketName,
        String prefix,
        String domain,
        String credentialSecretRef,
        boolean isDefault,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record ObjectMeta(
        String objectId,
        String providerId,
        String displayName,
        String contentType,
        long sizeBytes,
        String contentSha256,
        String ownerAppCode,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Presign(
        String url,
        String method,
        String objectId,
        String providerId,
        String storageKey,
        long expiresAtEpochSeconds
    ) {}

    /** S3 凭证由插件从 Secret 解析后传入；LOCAL 时 access/secret 忽略。 */
    record S3Credentials(String accessKey, String secretKey) {}

    Provider createProvider(
        String providerId,
        String displayName,
        String providerType,
        String endpoint,
        String region,
        String bucketName,
        String prefix,
        String domain,
        String credentialSecretRef,
        boolean makeDefault
    );

    Provider updateProvider(
        String providerId,
        String displayName,
        String endpoint,
        String region,
        String bucketName,
        String prefix,
        String domain,
        String credentialSecretRef,
        long expectedRevision
    );

    Provider disableProvider(String providerId, long expectedRevision);

    Provider setDefaultProvider(String providerId, long expectedRevision);

    Optional<Provider> findActiveProvider(String providerId);

    Optional<Provider> findDefaultProvider();

    List<Provider> listActiveProviders();

    /**
     * @param providerId 可选；空则用默认 ACTIVE provider
     * @param credentials S3 必填；LOCAL 可 null
     */
    ObjectMeta put(
        String objectId,
        String displayName,
        String contentType,
        String ownerAppCode,
        String providerId,
        S3Credentials credentials,
        byte[] content
    );

    Presign presignPut(
        String objectId,
        String displayName,
        String contentType,
        String ownerAppCode,
        String providerId,
        S3Credentials credentials,
        int expireSeconds
    );

    Presign presignGet(
        String objectId,
        S3Credentials credentials,
        int expireSeconds
    );

    /** 预签名 PUT 完成后登记元数据（调用方保证对象已在桶中）。 */
    ObjectMeta confirmPresignedPut(
        String objectId,
        String providerId,
        String displayName,
        String contentType,
        String ownerAppCode,
        String storageKey,
        long sizeBytes,
        String contentSha256
    );

    Optional<ObjectMeta> findActive(String objectId);

    List<ObjectMeta> listActive(String ownerAppCode);

    ObjectMeta disable(String objectId, long expectedRevision);

    /** 进程内读取；禁止经 Gate 返回。 */
    byte[] openMaterial(String objectId, S3Credentials credentials);
}
