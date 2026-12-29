package io.framework.api.search;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 搜索：索引目录 + 文档 + 查询执行账本（ADR-0048/0054/0061/0080/0134/0167）。
 *
 * <p>服务标识：{@code framework.search.index} / {@code 1.0.0}。
 *
 * <p>{@code indexId}/{@code queryId} 在 APP 内唯一；Gate 必须传 CallerApp owner。
 */
public interface SearchIndexAccess {
    String SERVICE_ID = "framework.search.index";
    String CONTRACT_VERSION = "1.0.0";

    record Index(
            String indexId,
            String displayName,
            String ownerAppCode,
            String status,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Document(
            String indexId,
            String documentId,
            String ownerAppCode,
            String bodyJson,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    record Query(
            String queryId,
            String indexId,
            String ownerAppCode,
            String queryJson,
            String status,
            String resultJson,
            String lastError,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}

    Index create(String indexId, String displayName, String ownerAppCode);

    Index update(String indexId, String displayName, long expectedRevision, String ownerAppCode);

    Index disable(String indexId, long expectedRevision, String ownerAppCode);

    /**
     * Host-internal enumeration of all ACTIVE indexes（含跨 APP）。 Gate 必须用 {@link
     * #listActive(String)}。
     */
    List<Index> listActive();

    /** 按归属过滤 ACTIVE indexes；Gate 路径必填 {@code ownerAppCode}。 */
    List<Index> listActive(String ownerAppCode);

    Optional<Index> find(String indexId, String ownerAppCode);

    Optional<Index> findActive(String indexId, String ownerAppCode);

    Document upsertDocument(
            String indexId, String documentId, String ownerAppCode, String bodyJson);

    boolean deleteDocument(String indexId, String documentId, String ownerAppCode);

    Optional<Document> findDocument(String indexId, String documentId, String ownerAppCode);

    List<Document> listDocuments(String indexId, String ownerAppCode, int limit);

    Query appendAccepted(String queryId, String indexId, String ownerAppCode, String queryJson);

    Optional<Query> findQuery(String queryId, String ownerAppCode);

    List<Query> listAccepted(int limit);

    Query markCompleted(
            String queryId, String ownerAppCode, long expectedRevision, String resultJson);

    Query markFailed(String queryId, String ownerAppCode, long expectedRevision, String error);
}
