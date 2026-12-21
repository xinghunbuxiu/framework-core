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
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 搜索索引、文档与查询执行账本（ADR-0048/0054/0061/0080/0134）。
 */
@Service
public class SearchIndexService implements SearchIndexAccess {
    private static final Pattern INDEX_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$");
    private static final Pattern DOCUMENT_ID_PATTERN =
        Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._:-]{0,127}$");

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
    private static final Field<JSONB> RESULT_JSON = DSL.field(DSL.name("result_json"), JSONB.class);
    private static final Field<String> LAST_ERROR = DSL.field(DSL.name("last_error"), String.class);

    private static final Table<?> DOCUMENT = DSL.table(DSL.name("fw_plugin_search_document"));
    private static final Field<String> DOCUMENT_ID_COL = DSL.field(DSL.name("document_id"), String.class);
    private static final Field<JSONB> BODY_JSON = DSL.field(DSL.name("body_json"), JSONB.class);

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
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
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
    public Document upsertDocument(String indexId, String documentId, String bodyJson) {
        String index = requireId(indexId);
        if (findActive(index).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "indexId not found or inactive");
        String docId = requireDocumentId(documentId);
        String body = requireBody(bodyJson);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        Optional<Document> existing = findDocument(index, docId);
        if (existing.isEmpty()) {
            dsl.insertInto(DOCUMENT)
                .set(INDEX_ID_COL, index)
                .set(DOCUMENT_ID_COL, docId)
                .set(BODY_JSON, JSONB.valueOf(body))
                .set(REVISION, 1L)
                .set(CREATED_AT, now)
                .set(UPDATED_AT, now)
                .execute();
        } else {
            dsl.update(DOCUMENT)
                .set(BODY_JSON, JSONB.valueOf(body))
                .set(REVISION, existing.get().revision() + 1)
                .set(UPDATED_AT, currentOffsetDateTime())
                .where(INDEX_ID_COL.eq(index).and(DOCUMENT_ID_COL.eq(docId)))
                .execute();
        }
        return findDocument(index, docId).orElseThrow();
    }

    @Override
    @Transactional
    public boolean deleteDocument(String indexId, String documentId) {
        String index = requireId(indexId);
        String docId = requireDocumentId(documentId);
        return dsl.deleteFrom(DOCUMENT)
            .where(INDEX_ID_COL.eq(index).and(DOCUMENT_ID_COL.eq(docId)))
            .execute() > 0;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Document> findDocument(String indexId, String documentId) {
        String index = requireId(indexId);
        String docId = requireDocumentId(documentId);
        return Optional.ofNullable(dsl.selectFrom(DOCUMENT)
                .where(INDEX_ID_COL.eq(index).and(DOCUMENT_ID_COL.eq(docId)))
                .fetchOne())
            .map(this::mapDocument);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Document> listDocuments(String indexId, int limit) {
        String index = requireId(indexId);
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(DOCUMENT)
            .where(INDEX_ID_COL.eq(index))
            .orderBy(UPDATED_AT.desc())
            .limit(limit)
            .fetch(this::mapDocument);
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
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        dsl.insertInto(QUERY)
            .set(QUERY_ID, qid)
            .set(INDEX_ID_COL, index)
            .set(QUERY_JSON, JSONB.valueOf(body))
            .set(STATUS, SearchCodes.QUERY_ACCEPTED)
            .setNull(RESULT_JSON)
            .setNull(LAST_ERROR)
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
    public Query markCompleted(String queryId, long expectedRevision, String resultJson) {
        String qid = requireQueryId(queryId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String result = requireQueryJson(resultJson);
        int updated = dsl.update(QUERY)
            .set(STATUS, SearchCodes.QUERY_COMPLETED)
            .set(RESULT_JSON, JSONB.valueOf(result))
            .setNull(LAST_ERROR)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(QUERY_ID.eq(qid)
                .and(STATUS.eq(SearchCodes.QUERY_ACCEPTED))
                .and(REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Query revision conflict");
        return findQuery(qid).orElseThrow();
    }

    @Override
    @Transactional
    public Query markFailed(String queryId, long expectedRevision, String error) {
        String qid = requireQueryId(queryId);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String truncated = truncateError(error);
        int updated = dsl.update(QUERY)
            .set(STATUS, SearchCodes.QUERY_FAILED)
            .set(LAST_ERROR, truncated)
            .set(REVISION, expectedRevision + 1)
            .set(UPDATED_AT, currentOffsetDateTime())
            .where(QUERY_ID.eq(qid)
                .and(STATUS.eq(SearchCodes.QUERY_ACCEPTED))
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

    private Document mapDocument(Record row) {
        JSONB body = row.get(BODY_JSON);
        return new Document(
            row.get(INDEX_ID_COL),
            row.get(DOCUMENT_ID_COL),
            body == null ? "{}" : body.data(),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private Query mapQuery(Record row) {
        JSONB body = row.get(QUERY_JSON);
        JSONB result = row.get(RESULT_JSON);
        return new Query(
            row.get(QUERY_ID),
            row.get(INDEX_ID_COL),
            body == null ? "{}" : body.data(),
            row.get(STATUS),
            result == null ? null : result.data(),
            row.get(LAST_ERROR),
            row.get(REVISION),
            row.get(CREATED_AT),
            row.get(UPDATED_AT));
    }

    private static String requireId(String indexId) {
        if (indexId == null || !INDEX_ID.matcher(indexId).matches())
            throw new IllegalArgumentException("Invalid indexId");
        return indexId;
    }

    private static String requireDocumentId(String documentId) {
        if (documentId == null || !DOCUMENT_ID_PATTERN.matcher(documentId).matches())
            throw new IllegalArgumentException("Invalid documentId");
        return documentId;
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

    private static String requireBody(String bodyJson) {
        if (bodyJson == null || bodyJson.isBlank())
            return "{}";
        if (bodyJson.length() > 1_048_576)
            throw new IllegalArgumentException("bodyJson exceeds 1MiB");
        return bodyJson;
    }

    private static String truncateError(String error) {
        if (error == null || error.isBlank())
            return null;
        String trimmed = error.trim();
        return trimmed.length() <= 1000 ? trimmed : trimmed.substring(0, 1000);
    }
}
