package io.framework.integration.internal;

import static io.framework.integration.internal.IntegrationConnectionRules.requireConnectionId;
import static io.framework.integration.internal.IntegrationConnectionRules.requireDirection;
import static io.framework.integration.internal.IntegrationConnectionRules.requireJobId;
import static io.framework.integration.internal.IntegrationConnectionRules.requireJsonObject;
import static io.framework.integration.internal.IntegrationConnectionRules.requireOwnerAppCode;
import static io.framework.integration.internal.IntegrationConnectionRules.requireResourceType;
import static io.framework.integration.internal.IntegrationConnectionRules.requireResponseObject;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_CREATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_DIRECTION;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_HTTP_STATUS;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_JOB_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_OWNER;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_REQUEST;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_TYPE;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESPONSE;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_REVISION;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_STATUS;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_UPDATED_AT;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.integration.IntegrationConnectionAccess.SyncJob;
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

/** Sync job persistence and owner/status/revision-guarded result transitions. */
@Service
public class IntegrationSyncJobService {

    private final DSLContext dsl;

    private final IntegrationConnectionStore connections;

    public IntegrationSyncJobService(DSLContext dsl, IntegrationConnectionStore connections) {
        this.dsl = dsl;
        this.connections = connections;
    }

    @Transactional
    public SyncJob appendAcceptedSyncJob(
            String jobId,
            String connectionId,
            String ownerAppCode,
            String direction,
            String resourceType,
            String requestJson) {
        String jid = requireJobId(jobId);
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String dir = requireDirection(direction);
        String resource = requireResourceType(resourceType);
        if (connections.findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        String request = requireJsonObject(requestJson, "requestJson");
        if (dsl.fetchExists(
                dsl.selectOne().from(SYNC).where(SYNC_JOB_ID.eq(jid).and(SYNC_OWNER.eq(owner)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sync job already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(SYNC)
                .set(SYNC_JOB_ID, jid)
                .set(SYNC_CONNECTION_ID, cid)
                .set(SYNC_OWNER, owner)
                .set(SYNC_DIRECTION, dir)
                .set(SYNC_RESOURCE_TYPE, resource)
                .set(SYNC_REQUEST, JSONB.valueOf(request))
                .set(SYNC_STATUS, IntegrationConnectionCodes.SYNC_ACCEPTED)
                .set(SYNC_REVISION, 1L)
                .set(SYNC_CREATED_AT, now)
                .set(SYNC_UPDATED_AT, now)
                .execute();
        return findSyncJob(jid, owner).orElseThrow();
    }

    @Transactional(readOnly = true)
    public Optional<SyncJob> findSyncJob(String jobId, String ownerAppCode) {
        String jid = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(SYNC)
                                .where(SYNC_JOB_ID.eq(jid).and(SYNC_OWNER.eq(owner)))
                                .fetchOne())
                .map(this::toSyncJob);
    }

    @Transactional(readOnly = true)
    public List<SyncJob> listAcceptedSyncJobs(String connectionId, String ownerAppCode, int limit) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        return dsl.selectFrom(SYNC)
                .where(
                        SYNC_CONNECTION_ID
                                .eq(cid)
                                .and(SYNC_OWNER.eq(owner))
                                .and(SYNC_STATUS.eq(IntegrationConnectionCodes.SYNC_ACCEPTED)))
                .orderBy(SYNC_CREATED_AT.asc())
                .limit(limit)
                .fetch(this::toSyncJob);
    }

    @Transactional(readOnly = true)
    public List<SyncJob> listAcceptedSyncJobs(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(SYNC)
                .where(SYNC_STATUS.eq(IntegrationConnectionCodes.SYNC_ACCEPTED))
                .orderBy(SYNC_CREATED_AT.asc())
                .limit(limit)
                .fetch(this::toSyncJob);
    }

    @Transactional
    public SyncJob markSyncCompleted(String jobId, String ownerAppCode, long expectedRevision) {
        return transitionSyncJob(
                jobId,
                ownerAppCode,
                expectedRevision,
                IntegrationConnectionCodes.SYNC_ACCEPTED,
                IntegrationConnectionCodes.SYNC_COMPLETED);
    }

    @Transactional
    public SyncJob markSyncFailed(String jobId, String ownerAppCode, long expectedRevision) {
        return transitionSyncJob(
                jobId,
                ownerAppCode,
                expectedRevision,
                IntegrationConnectionCodes.SYNC_ACCEPTED,
                IntegrationConnectionCodes.SYNC_FAILED);
    }

    @Transactional
    public SyncJob finishSyncWithHttp(
            String jobId,
            String ownerAppCode,
            long expectedRevision,
            String toStatus,
            int httpStatus,
            String responseJson) {
        String jid = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (!IntegrationConnectionCodes.SYNC_COMPLETED.equals(toStatus)
                && !IntegrationConnectionCodes.SYNC_FAILED.equals(toStatus))
            throw new IllegalArgumentException("toStatus must be COMPLETED or FAILED");
        if (httpStatus < 100 || httpStatus > 599)
            throw new IllegalArgumentException("httpStatus is invalid");
        String response = requireResponseObject(responseJson);
        int updated =
                dsl.update(SYNC)
                        .set(SYNC_STATUS, toStatus)
                        .set(SYNC_HTTP_STATUS, httpStatus)
                        .set(SYNC_RESPONSE, JSONB.valueOf(response))
                        .set(SYNC_REVISION, expectedRevision + 1)
                        .set(SYNC_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                SYNC_JOB_ID
                                        .eq(jid)
                                        .and(SYNC_OWNER.eq(owner))
                                        .and(
                                                SYNC_STATUS.eq(
                                                        IntegrationConnectionCodes.SYNC_ACCEPTED))
                                        .and(SYNC_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Sync job revision mismatch or not ACCEPTED");
        return findSyncJob(jid, owner).orElseThrow();
    }

    @Transactional
    public SyncJob finishInboundSyncMapped(
            String jobId, String ownerAppCode, long expectedRevision, String responseJson) {
        String jid = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String response = requireResponseObject(responseJson);
        int updated =
                dsl.update(SYNC)
                        .set(SYNC_STATUS, IntegrationConnectionCodes.SYNC_COMPLETED)
                        .set(SYNC_RESPONSE, JSONB.valueOf(response))
                        .set(SYNC_REVISION, expectedRevision + 1)
                        .set(SYNC_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                SYNC_JOB_ID
                                        .eq(jid)
                                        .and(SYNC_OWNER.eq(owner))
                                        .and(
                                                SYNC_STATUS.eq(
                                                        IntegrationConnectionCodes.SYNC_ACCEPTED))
                                        .and(
                                                SYNC_DIRECTION.eq(
                                                        IntegrationConnectionCodes
                                                                .SYNC_DIRECTION_INBOUND))
                                        .and(SYNC_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Sync job revision mismatch, not ACCEPTED, or not INBOUND");
        return findSyncJob(jid, owner).orElseThrow();
    }

    private SyncJob transitionSyncJob(
            String jobId,
            String ownerAppCode,
            long expectedRevision,
            String fromStatus,
            String toStatus) {
        String jid = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(SYNC)
                        .set(SYNC_STATUS, toStatus)
                        .set(SYNC_REVISION, expectedRevision + 1)
                        .set(SYNC_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                SYNC_JOB_ID
                                        .eq(jid)
                                        .and(SYNC_OWNER.eq(owner))
                                        .and(SYNC_STATUS.eq(fromStatus))
                                        .and(SYNC_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Sync job revision mismatch or not in " + fromStatus);
        return findSyncJob(jid, owner).orElseThrow();
    }

    private SyncJob toSyncJob(Record row) {
        JSONB request = row.get(SYNC_REQUEST);
        JSONB response = row.get(SYNC_RESPONSE);
        return new SyncJob(
                row.get(SYNC_JOB_ID),
                row.get(SYNC_CONNECTION_ID),
                row.get(SYNC_OWNER),
                row.get(SYNC_DIRECTION),
                row.get(SYNC_RESOURCE_TYPE),
                request == null ? "{}" : request.data(),
                row.get(SYNC_STATUS),
                row.get(SYNC_HTTP_STATUS),
                response == null ? null : response.data(),
                row.get(SYNC_REVISION),
                row.get(SYNC_CREATED_AT),
                row.get(SYNC_UPDATED_AT));
    }
}
