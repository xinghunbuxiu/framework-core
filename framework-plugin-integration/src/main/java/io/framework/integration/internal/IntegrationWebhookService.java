package io.framework.integration.internal;

import static io.framework.integration.internal.IntegrationConnectionRules.requireConnectionId;
import static io.framework.integration.internal.IntegrationConnectionRules.requireEventId;
import static io.framework.integration.internal.IntegrationConnectionRules.requireJsonObject;
import static io.framework.integration.internal.IntegrationConnectionRules.requireOwnerAppCode;
import static io.framework.integration.internal.IntegrationConnectionRules.requireResourceType;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_CREATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_DIRECTION;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_JOB_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_OWNER;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_REQUEST;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_RESOURCE_TYPE;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_REVISION;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_STATUS;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_UPDATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_CREATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_EVENT_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_OWNER;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_PAYLOAD;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_REVISION;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_STATUS;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_UPDATED_AT;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.integration.IntegrationConnectionAccess.WebhookEvent;
import io.framework.api.integration.IntegrationConnectionAccess.WebhookSyncFanOut;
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
 * Webhook acceptance and completion; webhook/inbound-sync fan-out commits atomically under one App
 * owner.
 */
@Service
public class IntegrationWebhookService {

    private final DSLContext dsl;

    private final IntegrationConnectionStore connections;

    private final IntegrationSyncJobService jobs;

    public IntegrationWebhookService(
            DSLContext dsl,
            IntegrationConnectionStore connections,
            IntegrationSyncJobService jobs) {
        this.dsl = dsl;
        this.connections = connections;
        this.jobs = jobs;
    }

    @Transactional
    public WebhookEvent appendAcceptedWebhook(
            String eventId, String connectionId, String ownerAppCode, String payloadJson) {
        String eid = requireEventId(eventId);
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (connections.findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        String payload = requireJsonObject(payloadJson, "payloadJson");
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(WEBHOOK)
                        .where(WEBHOOK_EVENT_ID.eq(eid).and(WEBHOOK_OWNER.eq(owner)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Webhook event already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(WEBHOOK)
                .set(WEBHOOK_EVENT_ID, eid)
                .set(WEBHOOK_CONNECTION_ID, cid)
                .set(WEBHOOK_OWNER, owner)
                .set(WEBHOOK_PAYLOAD, JSONB.valueOf(payload))
                .set(WEBHOOK_STATUS, IntegrationConnectionCodes.WEBHOOK_ACCEPTED)
                .set(WEBHOOK_REVISION, 1L)
                .set(WEBHOOK_CREATED_AT, now)
                .set(WEBHOOK_UPDATED_AT, now)
                .execute();
        return findWebhook(eid, owner).orElseThrow();
    }

    @Transactional
    public WebhookSyncFanOut appendAcceptedWebhookWithInboundSync(
            String eventId,
            String connectionId,
            String ownerAppCode,
            String payloadJson,
            String resourceType) {
        String eid = requireEventId(eventId);
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        if (connections.findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        String payload = requireJsonObject(payloadJson, "payloadJson");
        if (dsl.fetchExists(
                dsl.selectOne()
                        .from(WEBHOOK)
                        .where(WEBHOOK_EVENT_ID.eq(eid).and(WEBHOOK_OWNER.eq(owner)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Webhook event already exists");
        if (dsl.fetchExists(
                dsl.selectOne().from(SYNC).where(SYNC_JOB_ID.eq(eid).and(SYNC_OWNER.eq(owner)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sync job already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(WEBHOOK)
                .set(WEBHOOK_EVENT_ID, eid)
                .set(WEBHOOK_CONNECTION_ID, cid)
                .set(WEBHOOK_OWNER, owner)
                .set(WEBHOOK_PAYLOAD, JSONB.valueOf(payload))
                .set(WEBHOOK_STATUS, IntegrationConnectionCodes.WEBHOOK_ACCEPTED)
                .set(WEBHOOK_REVISION, 1L)
                .set(WEBHOOK_CREATED_AT, now)
                .set(WEBHOOK_UPDATED_AT, now)
                .execute();
        dsl.insertInto(SYNC)
                .set(SYNC_JOB_ID, eid)
                .set(SYNC_CONNECTION_ID, cid)
                .set(SYNC_OWNER, owner)
                .set(SYNC_DIRECTION, IntegrationConnectionCodes.SYNC_DIRECTION_INBOUND)
                .set(SYNC_RESOURCE_TYPE, resource)
                .set(SYNC_REQUEST, JSONB.valueOf(payload))
                .set(SYNC_STATUS, IntegrationConnectionCodes.SYNC_ACCEPTED)
                .set(SYNC_REVISION, 1L)
                .set(SYNC_CREATED_AT, now)
                .set(SYNC_UPDATED_AT, now)
                .execute();
        return new WebhookSyncFanOut(
                findWebhook(eid, owner).orElseThrow(), jobs.findSyncJob(eid, owner).orElseThrow());
    }

    @Transactional(readOnly = true)
    public Optional<WebhookEvent> findWebhook(String eventId, String ownerAppCode) {
        String eid = requireEventId(eventId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(
                        dsl.selectFrom(WEBHOOK)
                                .where(WEBHOOK_EVENT_ID.eq(eid).and(WEBHOOK_OWNER.eq(owner)))
                                .fetchOne())
                .map(this::toWebhook);
    }

    @Transactional(readOnly = true)
    public List<WebhookEvent> listAcceptedWebhooks(
            String connectionId, String ownerAppCode, int limit) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        return dsl.selectFrom(WEBHOOK)
                .where(
                        WEBHOOK_CONNECTION_ID
                                .eq(cid)
                                .and(WEBHOOK_OWNER.eq(owner))
                                .and(
                                        WEBHOOK_STATUS.eq(
                                                IntegrationConnectionCodes.WEBHOOK_ACCEPTED)))
                .orderBy(WEBHOOK_CREATED_AT.asc())
                .limit(limit)
                .fetch(this::toWebhook);
    }

    @Transactional(readOnly = true)
    public List<WebhookEvent> listAcceptedWebhooks(int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(WEBHOOK)
                .where(WEBHOOK_STATUS.eq(IntegrationConnectionCodes.WEBHOOK_ACCEPTED))
                .orderBy(WEBHOOK_CREATED_AT.asc())
                .limit(limit)
                .fetch(this::toWebhook);
    }

    @Transactional
    public WebhookEvent markWebhookCompleted(
            String eventId, String ownerAppCode, long expectedRevision) {
        return transitionWebhook(
                eventId,
                ownerAppCode,
                expectedRevision,
                IntegrationConnectionCodes.WEBHOOK_ACCEPTED,
                IntegrationConnectionCodes.WEBHOOK_COMPLETED);
    }

    @Transactional
    public WebhookEvent markWebhookFailed(
            String eventId, String ownerAppCode, long expectedRevision) {
        return transitionWebhook(
                eventId,
                ownerAppCode,
                expectedRevision,
                IntegrationConnectionCodes.WEBHOOK_ACCEPTED,
                IntegrationConnectionCodes.WEBHOOK_FAILED);
    }

    private WebhookEvent transitionWebhook(
            String eventId,
            String ownerAppCode,
            long expectedRevision,
            String fromStatus,
            String toStatus) {
        String eid = requireEventId(eventId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated =
                dsl.update(WEBHOOK)
                        .set(WEBHOOK_STATUS, toStatus)
                        .set(WEBHOOK_REVISION, expectedRevision + 1)
                        .set(WEBHOOK_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                WEBHOOK_EVENT_ID
                                        .eq(eid)
                                        .and(WEBHOOK_OWNER.eq(owner))
                                        .and(WEBHOOK_STATUS.eq(fromStatus))
                                        .and(WEBHOOK_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Webhook event revision mismatch or not in " + fromStatus);
        return findWebhook(eid, owner).orElseThrow();
    }

    private WebhookEvent toWebhook(Record row) {
        JSONB payload = row.get(WEBHOOK_PAYLOAD);
        return new WebhookEvent(
                row.get(WEBHOOK_EVENT_ID),
                row.get(WEBHOOK_CONNECTION_ID),
                row.get(WEBHOOK_OWNER),
                payload == null ? "{}" : payload.data(),
                row.get(WEBHOOK_STATUS),
                row.get(WEBHOOK_REVISION),
                row.get(WEBHOOK_CREATED_AT),
                row.get(WEBHOOK_UPDATED_AT));
    }
}
