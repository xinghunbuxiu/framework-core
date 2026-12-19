package io.framework.api.search;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 搜索：索引目录 + 查询受理账本 + LOCAL 完成（ADR-0048/0054/0061/0080）。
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

    record Query(
        String queryId,
        String indexId,
        String queryJson,
        String status,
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

    Query appendAccepted(String queryId, String indexId, String queryJson);

    Optional<Query> findQuery(String queryId);

    List<Query> listAccepted(int limit);

    Query markCompleted(String queryId, long expectedRevision);

    Query markFailed(String queryId, long expectedRevision);
}
