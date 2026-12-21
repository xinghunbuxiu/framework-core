package io.framework.api.search;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 搜索：索引目录 + 文档 + 查询执行账本（ADR-0048/0054/0061/0080/0134）。
 *
 * <p>服务标识：{@code framework.search.index} / {@code 1.0.0}。
 */
public interface SearchIndexAccess {

    record Index(
        String indexId,
        String displayName,
        String status,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Document(
        String indexId,
        String documentId,
        String bodyJson,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    record Query(
        String queryId,
        String indexId,
        String queryJson,
        String status,
        String resultJson,
        String lastError,
        long revision,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    Index create(String indexId, String displayName);

    Index update(String indexId, String displayName, long expectedRevision);

    Index disable(String indexId, long expectedRevision);

    List<Index> listActive();

    Optional<Index> find(String indexId);

    Optional<Index> findActive(String indexId);

    Document upsertDocument(String indexId, String documentId, String bodyJson);

    boolean deleteDocument(String indexId, String documentId);

    Optional<Document> findDocument(String indexId, String documentId);

    List<Document> listDocuments(String indexId, int limit);

    Query appendAccepted(String queryId, String indexId, String queryJson);

    Optional<Query> findQuery(String queryId);

    List<Query> listAccepted(int limit);

    Query markCompleted(String queryId, long expectedRevision, String resultJson);

    Query markFailed(String queryId, long expectedRevision, String error);
}
