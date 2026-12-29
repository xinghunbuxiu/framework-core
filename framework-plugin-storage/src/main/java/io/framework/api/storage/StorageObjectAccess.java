package io.framework.api.storage;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 对象与存储后端目录。Gate 响应不含对象字节与密钥明文。
 *
 * <p>服务标识：{@code framework.storage.object} / {@code 1.0.0}（ADR-0039/0041/0139/0160/0161/0162）。
 *
 * <p>S3 PROVIDER 凭证：优先 {@code connectionId}（Integration {@code s3.compatible}）； 遗留 {@code
 * credentialSecretRef} 仍可用直至迁移完成。二者互斥。
 *
 * <p>ADR-0161：PROVIDER / OBJECT 读写均按 {@code ownerAppCode} 归属；默认 LOCAL 按 APP 懒创建。
 *
 * <p>ADR-0162：{@code objectId} 为 APP 内逻辑名，唯一约束 {@code (ownerAppCode, objectId)}； 物理 {@code
 * storage_key} 落在 {@code apps/<ownerAppCode>/…} 下。
 */
public interface StorageObjectAccess {
    String SERVICE_ID = "framework.storage.object";
    String CONTRACT_VERSION = "1.0.0";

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
            String connectionId,
            String ownerAppCode,
            boolean isDefault,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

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
            OffsetDateTime updatedAt) {}

    record Presign(
            String url,
            String method,
            String objectId,
            String providerId,
            String storageKey,
            long expiresAtEpochSeconds) {}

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
            String connectionId,
            String ownerAppCode,
            boolean makeDefault);

    Provider updateProvider(
            String providerId,
            String displayName,
            String endpoint,
            String region,
            String bucketName,
            String prefix,
            String domain,
            String credentialSecretRef,
            String connectionId,
            String ownerAppCode,
            long expectedRevision);

    Provider disableProvider(String providerId, long expectedRevision, String ownerAppCode);

    Provider setDefaultProvider(String providerId, long expectedRevision, String ownerAppCode);

    Optional<Provider> findActiveProvider(String providerId);

    /** ACTIVE Provider 且 {@code ownerAppCode} 匹配时返回；否则 empty。 */
    Optional<Provider> findActiveProvider(String providerId, String ownerAppCode);

    /** Legacy global default（无 owner 或平台遗留 {@code storage.local.default}）。 */
    Optional<Provider> findDefaultProvider();

    /** 指定 APP 的默认 ACTIVE Provider。 */
    Optional<Provider> findDefaultProvider(String ownerAppCode);

    /** 懒创建该 APP 的 LOCAL 默认空间（{@code storage.local.<appCode>}，prefix {@code apps/<appCode>/}）。 */
    Provider ensureDefaultLocalProvider(String ownerAppCode);

    /**
     * Host-internal enumeration of all ACTIVE Providers（含跨 APP）。 Gate / 业务插件必须用 {@link
     * #listActiveProviders(String)} 并传入 CallerApp owner。
     */
    List<Provider> listActiveProviders();

    /** 按归属过滤 ACTIVE Provider；Gate 路径必填 {@code ownerAppCode}。 */
    List<Provider> listActiveProviders(String ownerAppCode);

    /**
     * @param providerId 可选；空则用该 APP 默认 LOCAL provider
     * @param credentials S3 必填；LOCAL 可 null
     */
    ObjectMeta put(
            String objectId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String providerId,
            S3Credentials credentials,
            byte[] content);

    Presign presignPut(
            String objectId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String providerId,
            S3Credentials credentials,
            int expireSeconds);

    Presign presignGet(
            String objectId, String ownerAppCode, S3Credentials credentials, int expireSeconds);

    /**
     * 预签名 PUT 完成后将 PENDING 提升为 ACTIVE。 {@code storageKey} 必须与 pending 行一致；{@code sizeBytes} ≤ Gate
     * put 上限。
     */
    ObjectMeta confirmPresignedPut(
            String objectId,
            String providerId,
            String displayName,
            String contentType,
            String ownerAppCode,
            String storageKey,
            long sizeBytes,
            String contentSha256);

    /** ACTIVE 对象且 {@code ownerAppCode} 匹配时返回；否则 empty。 */
    Optional<ObjectMeta> findActive(String objectId, String ownerAppCode);

    /** 仅返回指定 APP 的 ACTIVE 对象；{@code ownerAppCode} 必填。 */
    List<ObjectMeta> listActive(String ownerAppCode);

    /**
     * ACTIVE→DISABLED 并尽力 purge blob（LOCAL 立即删；S3 需凭证）。 已 DISABLED 时幂等返回。{@code credentials} 对
     * LOCAL 可 null。
     */
    ObjectMeta disable(
            String objectId, long expectedRevision, String ownerAppCode, S3Credentials credentials);

    /**
     * @see #disable(String, long, String, S3Credentials)
     */
    default ObjectMeta disable(String objectId, long expectedRevision, String ownerAppCode) {
        return disable(objectId, expectedRevision, ownerAppCode, null);
    }

    /** 清理过期 PENDING；返回删除行数。S3 删除需凭证（按 provider 分组由调用方传入时可为 null 仅删元数据）。 */
    int purgeExpiredPending(S3Credentials credentials);

    /** 进程内读取；禁止经 Gate 返回。必须匹配 {@code ownerAppCode}。 */
    byte[] openMaterial(String objectId, String ownerAppCode, S3Credentials credentials);
}
