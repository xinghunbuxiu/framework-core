package io.framework.core.search;

import io.framework.api.search.SearchIndexAccess;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.jooq.Table;
import org.jooq.impl.DSL;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 搜索索引、查询受理与 LOCAL 完成 Host 薄存储（ADR-0048/0054/0061/0080）。
 */
@Service
public class SearchIndexService implements SearchIndexAccess {
    private static final Pattern INDEX_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");

    private static final Table<?> INDEX = DSL.table(DSL.name("fw_plugin_search_index"));
    private static final Field<String> INDEX_ID_COL = DSL.field(DSL.name("index_id"), String.class);
    private static final Field<String> DISPLAY_NAME = DSL.field(DSL.name("display_name"), String.class);
    private static final Field<String> STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> QUERY = DSL.table(DSL.name("fw_plugin_search_query"));
    private static final Field<String> QUERY_ID = DSL.field(DSL.name("query_id"), String.class);
    private static final Field<JSONB> QUERY_JSON = DSL.field(DSL.name("query_json"), JSONB.class);

    private final DSLContext dsl;

    public SearchIndexService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Index create(String indexId, String displayName) {
        String id = requireId(indexId);
        String name = requireDisplayName(displayName);
        if (dsl.fetchExists(dsl.selectOne().from(INDEX).where(INDEX_ID_COL.eq(id))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Index already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(INDEX)
            .set(INDEX_ID_COL, id)
            .set(DISPLAY_NAME, name)
            .set(STATUS, SearchCodes.STATUS_ACTIVE)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Index update(String indexId, String displayName, long expectedRevision) {
        String id = requireId(indexId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String name = requireDisplayName(displayName);
        int updated = dsl.update(INDEX)
            .set(DISPLAY_NAME, name)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(INDEX_ID_COL.eq(id)
                .and(STATUS.eq(SearchCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Index revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional
    public Index disable(String indexId, long expectedRevision) {
        String id = requireId(indexId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(INDEX)
            .set(STATUS, SearchCodes.STATUS_DISABLED)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(INDEX_ID_COL.eq(id)
                .and(STATUS.eq(SearchCodes.STATUS_ACTIVE))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Index revision conflict");
        return find(id).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Index> listActive() {
        return dsl.selectFrom(INDEX)
            .where(STATUS.eq(SearchCodes.STATUS_ACTIVE))
            .orderBy(INDEX_ID_COL.asc())
            .fetch(this::mapIndex);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Index> find(String indexId) {
        String id = requireId(indexId);
        return Optional.ofNullable(dsl.selectFrom(INDEX).where(INDEX_ID_COL.eq(id)).fetchOne())
            .map(this::mapIndex);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Index> findActive(String indexId) {
        return find(indexId).filter(index -> SearchCodes.STATUS_ACTIVE.equals(index.status()));
    }

    @Override
    @Transactional
    public Query appendAccepted(String queryId, String indexId, String queryJson) {
        String qid = requireQueryId(queryId);
        String index = requireId(indexId);
        if (findActive(index).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "indexId not found or inactive");
        String body = requireQueryJson(queryJson);
        if (dsl.fetchExists(dsl.selectOne().from(QUERY).where(QUERY_ID.eq(qid))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Query already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(QUERY)
            .set(QUERY_ID, qid)
            .set(INDEX_ID_COL, index)
            .set(QUERY_JSON, JSONB.valueOf(body))
            .set(STATUS, SearchCodes.QUERY_ACCEPTED)
            .set(REVISION, 1L)
            .set(CREATED_AT, now)
            .set(UPDATED_AT, now)
            .execute();
        return findQuery(qid).orElseThrow();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Query> findQuery(String queryId) {
        String qid = requireQueryId(queryId);
        return Optional.ofNullable(dsl.selectFrom(QUERY).where(QUERY_ID.eq(qid)).fetchOne())
            .map(this::mapQuery);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Query> listAccepted(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(QUERY)
            .where(STATUS.eq(SearchCodes.QUERY_ACCEPTED))
            .orderBy(CREATED_AT.asc())
            .limit(limit)
            .fetch(this::mapQuery);
    }

    @Override
    @Transactional
    public Query markCompleted(String queryId, long expectedRevision) {
        return transitionQuery(queryId, expectedRevision,
            SearchCodes.QUERY_ACCEPTED, SearchCodes.QUERY_COMPLETED);
    }

    @Override
    @Transactional
    public Query markFailed(String queryId, long expectedRevision) {
        return transitionQuery(queryId, expectedRevision,
            SearchCodes.QUERY_ACCEPTED, SearchCodes.QUERY_FAILED);
    }

    private Query transitionQuery(
        String queryId,
        long expectedRevision,
        String fromStatus,
        String toStatus
    ) {
        String qid = requireQueryId(queryId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(QUERY)
            .set(STATUS, toStatus)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(QUERY_ID.eq(qid)
                .and(STATUS.eq(fromStatus))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Query revision conflict");
        return findQuery(qid).orElseThrow();
    }

    private Index mapIndex(Record row) {
        return new Index(
            row.get(INDEX_ID_COL),
            row.get(DISPLAY_NAME),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private Query mapQuery(Record row) {
        JSONB body = row.get(QUERY_JSON);
        return new Query(
            row.get(QUERY_ID),
            row.get(INDEX_ID_COL),
            body == null ? "{}" : body.data(),
            row.get(STATUS),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private static String requireId(String indexId) {
        if (indexId == null || !INDEX_ID.matcher(indexId).matches())
            throw new IllegalArgumentException("Invalid indexId");
        return indexId;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank() || displayName.length() > 200)
            throw new IllegalArgumentException("displayName is required (max 200)");
        return displayName.trim();
    }

    private static String requireQueryId(String queryId) {
        if (queryId == null || queryId.isBlank() || queryId.length() > 64)
            throw new IllegalArgumentException("queryId is required (max 64)");
        return queryId.trim();
    }

    private static String requireQueryJson(String queryJson) {
        if (queryJson == null || queryJson.isBlank())
            return "{}";
        if (queryJson.length() > 1_048_576)
            throw new IllegalArgumentException("queryJson exceeds 1MiB");
        return queryJson;
    }
}
