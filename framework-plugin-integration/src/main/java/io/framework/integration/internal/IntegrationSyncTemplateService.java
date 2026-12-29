package io.framework.integration.internal;

import static io.framework.integration.internal.IntegrationConnectionRules.requireConnectionId;
import static io.framework.integration.internal.IntegrationConnectionRules.requireHttpMethod;
import static io.framework.integration.internal.IntegrationConnectionRules.requireHttpPath;
import static io.framework.integration.internal.IntegrationConnectionRules.requireJsonObject;
import static io.framework.integration.internal.IntegrationConnectionRules.requireOwnerAppCode;
import static io.framework.integration.internal.IntegrationConnectionRules.requireResourceType;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_MAPPING;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_MAPPING_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_MAPPING_CREATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_MAPPING_OWNER;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_MAPPING_RESOURCE_TYPE;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_MAPPING_REVISION;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_MAPPING_SPEC;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_MAPPING_UPDATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_OWNER;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_CREATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_HEADERS;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_METHOD;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_OWNER;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_PATH;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_QUERY;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_REVISION;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_TYPE;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_TYPE_COL;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_UPDATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_STATUS;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.integration.IntegrationConnectionAccess.SyncMapping;
import io.framework.api.integration.IntegrationConnectionAccess.SyncResourceTemplate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Owns resource templates and field mappings; catalog deletion refuses outstanding accepted work.
 */
@Service
public class IntegrationSyncTemplateService {

    private final DSLContext dsl;

    private final IntegrationConnectionStore connections;

    public IntegrationSyncTemplateService(DSLContext dsl, IntegrationConnectionStore connections) {
        this.dsl = dsl;
        this.connections = connections;
    }

    @Transactional
    public SyncResourceTemplate createSyncResource(
            String connectionId,
            String ownerAppCode,
            String resourceType,
            String method,
            String path,
            String headersJson,
            String queryJson) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        String httpMethod = requireHttpMethod(method);
        String httpPath = requireHttpPath(path);
        String headers = requireJsonObject(headersJson, "headersJson");
        String query = requireJsonObject(queryJson, "queryJson");
        if (connections.findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(SYNC_RESOURCE)
                        .where(
                                SYNC_RESOURCE_CONNECTION_ID
                                        .eq(cid)
                                        .and(SYNC_RESOURCE_OWNER.eq(owner))
                                        .and(SYNC_RESOURCE_TYPE_COL.eq(resource)))))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Sync resource template already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(SYNC_RESOURCE)
                .set(SYNC_RESOURCE_CONNECTION_ID, cid)
                .set(SYNC_RESOURCE_OWNER, owner)
                .set(SYNC_RESOURCE_TYPE_COL, resource)
                .set(SYNC_RESOURCE_METHOD, httpMethod)
                .set(SYNC_RESOURCE_PATH, httpPath)
                .set(SYNC_RESOURCE_HEADERS, JSONB.valueOf(headers))
                .set(SYNC_RESOURCE_QUERY, JSONB.valueOf(query))
                .set(SYNC_RESOURCE_REVISION, 1L)
                .set(SYNC_RESOURCE_CREATED_AT, now)
                .set(SYNC_RESOURCE_UPDATED_AT, now)
                .execute();
        return findSyncResource(cid, owner, resource).orElseThrow();
    }

    @Transactional
    public SyncResourceTemplate updateSyncResource(
            String connectionId,
            String ownerAppCode,
            String resourceType,
            String method,
            String path,
            String headersJson,
            String queryJson,
            long expectedRevision) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        String httpMethod = requireHttpMethod(method);
        String httpPath = requireHttpPath(path);
        String headers = requireJsonObject(headersJson, "headersJson");
        String query = requireJsonObject(queryJson, "queryJson");
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (connections.findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        int updated =
                dsl.update(SYNC_RESOURCE)
                        .set(SYNC_RESOURCE_METHOD, httpMethod)
                        .set(SYNC_RESOURCE_PATH, httpPath)
                        .set(SYNC_RESOURCE_HEADERS, JSONB.valueOf(headers))
                        .set(SYNC_RESOURCE_QUERY, JSONB.valueOf(query))
                        .set(SYNC_RESOURCE_REVISION, expectedRevision + 1)
                        .set(SYNC_RESOURCE_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                SYNC_RESOURCE_CONNECTION_ID
                                        .eq(cid)
                                        .and(SYNC_RESOURCE_OWNER.eq(owner))
                                        .and(SYNC_RESOURCE_TYPE_COL.eq(resource))
                                        .and(SYNC_RESOURCE_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Sync resource template revision mismatch or missing");
        return findSyncResource(cid, owner, resource).orElseThrow();
    }

    @Transactional
    public void deleteSyncResource(
            String connectionId, String ownerAppCode, String resourceType, long expectedRevision) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        rejectCatalogDeleteWithAcceptedSync(cid, owner, resource);
        int deleted =
                dsl.deleteFrom(SYNC_RESOURCE)
                        .where(
                                SYNC_RESOURCE_CONNECTION_ID
                                        .eq(cid)
                                        .and(SYNC_RESOURCE_OWNER.eq(owner))
                                        .and(SYNC_RESOURCE_TYPE_COL.eq(resource))
                                        .and(SYNC_RESOURCE_REVISION.eq(expectedRevision)))
                        .execute();
        if (deleted != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Sync resource template revision mismatch or missing");
    }

    @Transactional(readOnly = true)
    public Optional<SyncResourceTemplate> findSyncResource(
            String connectionId, String ownerAppCode, String resourceType) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        return Optional.ofNullable(
                        dsl.selectFrom(SYNC_RESOURCE)
                                .where(
                                        SYNC_RESOURCE_CONNECTION_ID
                                                .eq(cid)
                                                .and(SYNC_RESOURCE_OWNER.eq(owner))
                                                .and(SYNC_RESOURCE_TYPE_COL.eq(resource)))
                                .fetchOne())
                .map(this::toSyncResource);
    }

    @Transactional(readOnly = true)
    public List<SyncResourceTemplate> listSyncResources(
            String connectionId, String ownerAppCode, int limit) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        return dsl.selectFrom(SYNC_RESOURCE)
                .where(SYNC_RESOURCE_CONNECTION_ID.eq(cid).and(SYNC_RESOURCE_OWNER.eq(owner)))
                .orderBy(SYNC_RESOURCE_CREATED_AT.asc())
                .limit(limit)
                .fetch(this::toSyncResource);
    }

    @Transactional
    public SyncMapping createSyncMapping(
            String connectionId, String ownerAppCode, String resourceType, String specJson) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        String spec = requireJsonObject(specJson, "specJson");
        if (connections.findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(SYNC_MAPPING)
                        .where(
                                SYNC_MAPPING_CONNECTION_ID
                                        .eq(cid)
                                        .and(SYNC_MAPPING_OWNER.eq(owner))
                                        .and(SYNC_MAPPING_RESOURCE_TYPE.eq(resource)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sync mapping already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(SYNC_MAPPING)
                .set(SYNC_MAPPING_CONNECTION_ID, cid)
                .set(SYNC_MAPPING_OWNER, owner)
                .set(SYNC_MAPPING_RESOURCE_TYPE, resource)
                .set(SYNC_MAPPING_SPEC, JSONB.valueOf(spec))
                .set(SYNC_MAPPING_REVISION, 1L)
                .set(SYNC_MAPPING_CREATED_AT, now)
                .set(SYNC_MAPPING_UPDATED_AT, now)
                .execute();
        return findSyncMapping(cid, owner, resource).orElseThrow();
    }

    @Transactional
    public SyncMapping updateSyncMapping(
            String connectionId,
            String ownerAppCode,
            String resourceType,
            String specJson,
            long expectedRevision) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        String spec = requireJsonObject(specJson, "specJson");
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (connections.findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        int updated =
                dsl.update(SYNC_MAPPING)
                        .set(SYNC_MAPPING_SPEC, JSONB.valueOf(spec))
                        .set(SYNC_MAPPING_REVISION, expectedRevision + 1)
                        .set(SYNC_MAPPING_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                SYNC_MAPPING_CONNECTION_ID
                                        .eq(cid)
                                        .and(SYNC_MAPPING_OWNER.eq(owner))
                                        .and(SYNC_MAPPING_RESOURCE_TYPE.eq(resource))
                                        .and(SYNC_MAPPING_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Sync mapping revision mismatch or missing");
        return findSyncMapping(cid, owner, resource).orElseThrow();
    }

    @Transactional
    public void deleteSyncMapping(
            String connectionId, String ownerAppCode, String resourceType, long expectedRevision) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        rejectCatalogDeleteWithAcceptedSync(cid, owner, resource);
        int deleted =
                dsl.deleteFrom(SYNC_MAPPING)
                        .where(
                                SYNC_MAPPING_CONNECTION_ID
                                        .eq(cid)
                                        .and(SYNC_MAPPING_OWNER.eq(owner))
                                        .and(SYNC_MAPPING_RESOURCE_TYPE.eq(resource))
                                        .and(SYNC_MAPPING_REVISION.eq(expectedRevision)))
                        .execute();
        if (deleted != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Sync mapping revision mismatch or missing");
    }

    @Transactional(readOnly = true)
    public Optional<SyncMapping> findSyncMapping(
            String connectionId, String ownerAppCode, String resourceType) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        return Optional.ofNullable(
                        dsl.selectFrom(SYNC_MAPPING)
                                .where(
                                        SYNC_MAPPING_CONNECTION_ID
                                                .eq(cid)
                                                .and(SYNC_MAPPING_OWNER.eq(owner))
                                                .and(SYNC_MAPPING_RESOURCE_TYPE.eq(resource)))
                                .fetchOne())
                .map(this::toSyncMapping);
    }

    @Transactional(readOnly = true)
    public List<SyncMapping> listSyncMappings(String connectionId, String ownerAppCode, int limit) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        return dsl.selectFrom(SYNC_MAPPING)
                .where(SYNC_MAPPING_CONNECTION_ID.eq(cid).and(SYNC_MAPPING_OWNER.eq(owner)))
                .orderBy(SYNC_MAPPING_CREATED_AT.asc())
                .limit(limit)
                .fetch(this::toSyncMapping);
    }

    private void rejectCatalogDeleteWithAcceptedSync(
            String connectionId, String ownerAppCode, String resourceType) {
        boolean hasAccepted =
                dsl.fetchExists(
                        dsl.selectOne()
                                .from(SYNC)
                                .where(
                                        SYNC_CONNECTION_ID
                                                .eq(connectionId)
                                                .and(SYNC_OWNER.eq(ownerAppCode))
                                                .and(SYNC_RESOURCE_TYPE.eq(resourceType))
                                                .and(
                                                        SYNC_STATUS.eq(
                                                                IntegrationConnectionCodes
                                                                        .SYNC_ACCEPTED))));
        if (hasAccepted)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Sync catalog has ACCEPTED Sync work");
    }

    private SyncMapping toSyncMapping(Record row) {
        JSONB spec = row.get(SYNC_MAPPING_SPEC);
        return new SyncMapping(
                row.get(SYNC_MAPPING_CONNECTION_ID),
                row.get(SYNC_MAPPING_RESOURCE_TYPE),
                spec == null ? "{}" : spec.data(),
                row.get(SYNC_MAPPING_REVISION),
                row.get(SYNC_MAPPING_CREATED_AT),
                row.get(SYNC_MAPPING_UPDATED_AT));
    }

    private SyncResourceTemplate toSyncResource(Record row) {
        JSONB headers = row.get(SYNC_RESOURCE_HEADERS);
        JSONB query = row.get(SYNC_RESOURCE_QUERY);
        return new SyncResourceTemplate(
                row.get(SYNC_RESOURCE_CONNECTION_ID),
                row.get(SYNC_RESOURCE_TYPE_COL),
                row.get(SYNC_RESOURCE_METHOD),
                row.get(SYNC_RESOURCE_PATH),
                headers == null ? "{}" : headers.data(),
                query == null ? "{}" : query.data(),
                row.get(SYNC_RESOURCE_REVISION),
                row.get(SYNC_RESOURCE_CREATED_AT),
                row.get(SYNC_RESOURCE_UPDATED_AT));
    }
}
