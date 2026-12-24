package io.framework.core.integration;

import io.framework.api.app.AppScope;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.records.FwPluginIntegrationConnectionRecord;
import io.framework.core.secret.SecretRefs;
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
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * 集成中心 CONNECTION + webhook/Sync 受理账本 + Sync 资源模板的 Host 薄存储
 * （ADR-0029/0107/0114/0115/0116/0117/0118/0164）。
 * 连接器目录与 secret 可用性由插件校验；Host 只校验句柄格式与持久化。
 */
@Service
public class IntegrationConnectionService implements IntegrationConnectionAccess {
    private static final Pattern CONNECTION_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z][a-z0-9_-]*)+$");
    private static final Pattern CONNECTOR_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z][a-z0-9_-]*)*$");
    private static final Pattern EVENT_ID =
        Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");
    private static final Pattern JOB_ID =
        Pattern.compile("^[A-Za-z0-9_.:-]{1,64}$");
    private static final Pattern RESOURCE_TYPE =
        Pattern.compile("^[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}$");

    private static final Table<?> WEBHOOK = DSL.table(DSL.name("fw_plugin_integration_webhook_event"));
    private static final Field<String> WEBHOOK_EVENT_ID = DSL.field(DSL.name("event_id"), String.class);
    private static final Field<String> WEBHOOK_CONNECTION_ID =
        DSL.field(DSL.name("connection_id"), String.class);
    /** ADR-0164：JOOQ 生成列同步前用 DSL 字段读写。 */
    private static final Field<String> WEBHOOK_OWNER =
        DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<JSONB> WEBHOOK_PAYLOAD =
        DSL.field(DSL.name("payload_json"), JSONB.class);
    private static final Field<String> WEBHOOK_STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Long> WEBHOOK_REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> WEBHOOK_CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> WEBHOOK_UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> SYNC = DSL.table(DSL.name("fw_plugin_integration_sync_job"));
    private static final Field<String> SYNC_JOB_ID = DSL.field(DSL.name("job_id"), String.class);
    private static final Field<String> SYNC_CONNECTION_ID =
        DSL.field(DSL.name("connection_id"), String.class);
    private static final Field<String> SYNC_OWNER =
        DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> SYNC_DIRECTION = DSL.field(DSL.name("direction"), String.class);
    private static final Field<String> SYNC_RESOURCE_TYPE =
        DSL.field(DSL.name("resource_type"), String.class);
    private static final Field<JSONB> SYNC_REQUEST =
        DSL.field(DSL.name("request_json"), JSONB.class);
    private static final Field<String> SYNC_STATUS = DSL.field(DSL.name("status"), String.class);
    private static final Field<Integer> SYNC_HTTP_STATUS =
        DSL.field(DSL.name("http_status"), Integer.class);
    private static final Field<JSONB> SYNC_RESPONSE =
        DSL.field(DSL.name("response_json"), JSONB.class);
    private static final Field<Long> SYNC_REVISION = DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> SYNC_CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> SYNC_UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> SYNC_RESOURCE =
        DSL.table(DSL.name("fw_plugin_integration_sync_resource"));
    private static final Field<String> SYNC_RESOURCE_CONNECTION_ID =
        DSL.field(DSL.name("connection_id"), String.class);
    private static final Field<String> SYNC_RESOURCE_OWNER =
        DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> SYNC_RESOURCE_TYPE_COL =
        DSL.field(DSL.name("resource_type"), String.class);
    private static final Field<String> SYNC_RESOURCE_METHOD =
        DSL.field(DSL.name("http_method"), String.class);
    private static final Field<String> SYNC_RESOURCE_PATH =
        DSL.field(DSL.name("path"), String.class);
    private static final Field<JSONB> SYNC_RESOURCE_HEADERS =
        DSL.field(DSL.name("headers_json"), JSONB.class);
    private static final Field<JSONB> SYNC_RESOURCE_QUERY =
        DSL.field(DSL.name("query_json"), JSONB.class);
    private static final Field<Long> SYNC_RESOURCE_REVISION =
        DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> SYNC_RESOURCE_CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> SYNC_RESOURCE_UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    private static final Table<?> SYNC_MAPPING =
        DSL.table(DSL.name("fw_plugin_integration_sync_mapping"));
    private static final Field<String> SYNC_MAPPING_CONNECTION_ID =
        DSL.field(DSL.name("connection_id"), String.class);
    private static final Field<String> SYNC_MAPPING_OWNER =
        DSL.field(DSL.name("owner_app_code"), String.class);
    private static final Field<String> SYNC_MAPPING_RESOURCE_TYPE =
        DSL.field(DSL.name("resource_type"), String.class);
    private static final Field<JSONB> SYNC_MAPPING_SPEC =
        DSL.field(DSL.name("spec_json"), JSONB.class);
    private static final Field<Long> SYNC_MAPPING_REVISION =
        DSL.field(DSL.name("revision"), Long.class);
    private static final Field<OffsetDateTime> SYNC_MAPPING_CREATED_AT =
        DSL.field(DSL.name("created_at"), OffsetDateTime.class);
    private static final Field<OffsetDateTime> SYNC_MAPPING_UPDATED_AT =
        DSL.field(DSL.name("updated_at"), OffsetDateTime.class);

    /** ADR-0160：非密连接参数；JOOQ 生成列同步前用 DSL 字段读写。 */
    private static final Field<JSONB> CONNECTION_CONFIG_JSON =
        DSL.field(DSL.name("config_json"), JSONB.class);

    private final DSLContext dsl;

    public IntegrationConnectionService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Connection create(String connectionId, String connectorId, String displayName,
                             String secretRef, String ownerAppCode, String configJson) {
        String id = requireConnectionId(connectionId);
        String connector = requireConnectorId(connectorId);
        String name = requireDisplayName(displayName);
        String owner = requireOwnerAppCode(ownerAppCode);
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");
        String config = normalizeConfigJson(configJson);

        if (dsl.fetchExists(Tables.FW_PLUGIN_INTEGRATION_CONNECTION,
            Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE.eq(owner))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection already exists");

        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID, id)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTOR_ID, connector)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.DISPLAY_NAME, name)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.SECRET_REF, handle)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE, owner)
            .set(CONNECTION_CONFIG_JSON, JSONB.valueOf(config))
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS, IntegrationConnectionCodes.STATUS_ACTIVE)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION, 1L)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CREATED_AT, now)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.UPDATED_AT, now)
            .execute();
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Connection update(String connectionId, String displayName, String secretRef,
                             String configJson, long expectedRevision, String ownerAppCode) {
        String id = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        String name = requireDisplayName(displayName);
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");
        String config = normalizeConfigJson(configJson);

        int updated = dsl.update(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.DISPLAY_NAME, name)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.SECRET_REF, handle)
            .set(CONNECTION_CONFIG_JSON, JSONB.valueOf(config))
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION, expectedRevision + 1)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.UPDATED_AT, currentOffsetDateTime())
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE.eq(owner))
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE))
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Override
    @Transactional
    public Connection delete(String connectionId, long expectedRevision, String ownerAppCode) {
        String id = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        boolean hasAcceptedWebhook = dsl.fetchExists(dsl.selectOne().from(WEBHOOK)
            .where(WEBHOOK_CONNECTION_ID.eq(id)
                .and(WEBHOOK_OWNER.eq(owner))
                .and(WEBHOOK_STATUS.eq(IntegrationConnectionCodes.WEBHOOK_ACCEPTED))));
        boolean hasAcceptedSync = dsl.fetchExists(dsl.selectOne().from(SYNC)
            .where(SYNC_CONNECTION_ID.eq(id)
                .and(SYNC_OWNER.eq(owner))
                .and(SYNC_STATUS.eq(IntegrationConnectionCodes.SYNC_ACCEPTED))));
        if (hasAcceptedWebhook || hasAcceptedSync)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Connection has ACCEPTED webhook or Sync work");
        int updated = dsl.update(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS, IntegrationConnectionCodes.STATUS_DISABLED)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION, expectedRevision + 1)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.UPDATED_AT, currentOffsetDateTime())
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE.eq(owner))
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE))
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection revision conflict");
        FwPluginIntegrationConnectionRecord row = dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE.eq(owner)))
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection not found");
        return toView(row);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Connection> listActive() {
        return listActive(null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Connection> listActive(String ownerAppCode) {
        var condition = Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS
            .eq(IntegrationConnectionCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null)
            condition = condition.and(
                Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE.eq(ownerFilter));
        return dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(condition)
            .orderBy(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.asc())
            .fetch(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Connection> findActive(String connectionId) {
        String id = requireConnectionId(connectionId);
        // ADR-0164: connectionId is APP-local; id-only is ambiguous when multiple owners share the name.
        var rows = dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE)))
            .fetch(this::toView);
        if (rows.size() != 1)
            return Optional.empty();
        return Optional.of(rows.get(0));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Connection> findActive(String connectionId, String ownerAppCode) {
        if (ownerAppCode == null || ownerAppCode.isBlank())
            return Optional.empty();
        String id = requireConnectionId(connectionId);
        String owner = ownerAppCode.trim();
        FwPluginIntegrationConnectionRecord row = dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE.eq(owner))
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE)))
            .fetchOne();
        return Optional.ofNullable(row).map(this::toView);
    }

    @Override
    @Transactional
    public WebhookEvent appendAcceptedWebhook(String eventId, String connectionId, String ownerAppCode,
                                              String payloadJson) {
        String eid = requireEventId(eventId);
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        String payload = requireJsonObject(payloadJson, "payloadJson");
        if (dsl.fetchExists(dsl.selectOne().from(WEBHOOK)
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

    @Override
    @Transactional
    public WebhookSyncFanOut appendAcceptedWebhookWithInboundSync(
        String eventId, String connectionId, String ownerAppCode, String payloadJson, String resourceType
    ) {
        String eid = requireEventId(eventId);
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        if (findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        String payload = requireJsonObject(payloadJson, "payloadJson");
        if (dsl.fetchExists(dsl.selectOne().from(WEBHOOK)
            .where(WEBHOOK_EVENT_ID.eq(eid).and(WEBHOOK_OWNER.eq(owner)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Webhook event already exists");
        if (dsl.fetchExists(dsl.selectOne().from(SYNC)
            .where(SYNC_JOB_ID.eq(eid).and(SYNC_OWNER.eq(owner)))))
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
            findWebhook(eid, owner).orElseThrow(),
            findSyncJob(eid, owner).orElseThrow());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WebhookEvent> findWebhook(String eventId, String ownerAppCode) {
        String eid = requireEventId(eventId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(dsl.selectFrom(WEBHOOK)
                .where(WEBHOOK_EVENT_ID.eq(eid).and(WEBHOOK_OWNER.eq(owner)))
                .fetchOne())
            .map(this::toWebhook);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WebhookEvent> listAcceptedWebhooks(String connectionId, String ownerAppCode, int limit) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        return dsl.selectFrom(WEBHOOK)
            .where(WEBHOOK_CONNECTION_ID.eq(cid)
                .and(WEBHOOK_OWNER.eq(owner))
                .and(WEBHOOK_STATUS.eq(IntegrationConnectionCodes.WEBHOOK_ACCEPTED)))
            .orderBy(WEBHOOK_CREATED_AT.asc())
            .limit(limit)
            .fetch(this::toWebhook);
    }

    @Override
    @Transactional(readOnly = true)
    public List<WebhookEvent> listAcceptedWebhooks(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(WEBHOOK)
            .where(WEBHOOK_STATUS.eq(IntegrationConnectionCodes.WEBHOOK_ACCEPTED))
            .orderBy(WEBHOOK_CREATED_AT.asc())
            .limit(limit)
            .fetch(this::toWebhook);
    }

    @Override
    @Transactional
    public WebhookEvent markWebhookCompleted(String eventId, String ownerAppCode, long expectedRevision) {
        return transitionWebhook(eventId, ownerAppCode, expectedRevision,
            IntegrationConnectionCodes.WEBHOOK_ACCEPTED, IntegrationConnectionCodes.WEBHOOK_COMPLETED);
    }

    @Override
    @Transactional
    public WebhookEvent markWebhookFailed(String eventId, String ownerAppCode, long expectedRevision) {
        return transitionWebhook(eventId, ownerAppCode, expectedRevision,
            IntegrationConnectionCodes.WEBHOOK_ACCEPTED, IntegrationConnectionCodes.WEBHOOK_FAILED);
    }

    private WebhookEvent transitionWebhook(
        String eventId,
        String ownerAppCode,
        long expectedRevision,
        String fromStatus,
        String toStatus
    ) {
        String eid = requireEventId(eventId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(WEBHOOK)
            .set(WEBHOOK_STATUS, toStatus)
            .set(WEBHOOK_REVISION, expectedRevision + 1)
            .set(WEBHOOK_UPDATED_AT, currentOffsetDateTime())
            .where(WEBHOOK_EVENT_ID.eq(eid)
                .and(WEBHOOK_OWNER.eq(owner))
                .and(WEBHOOK_STATUS.eq(fromStatus))
                .and(WEBHOOK_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Webhook event revision mismatch or not in " + fromStatus);
        return findWebhook(eid, owner).orElseThrow();
    }

    @Override
    @Transactional
    public SyncJob appendAcceptedSyncJob(String jobId, String connectionId, String ownerAppCode,
                                         String direction, String resourceType, String requestJson) {
        String jid = requireJobId(jobId);
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String dir = requireDirection(direction);
        String resource = requireResourceType(resourceType);
        if (findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        String request = requireJsonObject(requestJson, "requestJson");
        if (dsl.fetchExists(dsl.selectOne().from(SYNC)
            .where(SYNC_JOB_ID.eq(jid).and(SYNC_OWNER.eq(owner)))))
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

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncJob> findSyncJob(String jobId, String ownerAppCode) {
        String jid = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        return Optional.ofNullable(dsl.selectFrom(SYNC)
                .where(SYNC_JOB_ID.eq(jid).and(SYNC_OWNER.eq(owner)))
                .fetchOne())
            .map(this::toSyncJob);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncJob> listAcceptedSyncJobs(String connectionId, String ownerAppCode, int limit) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        return dsl.selectFrom(SYNC)
            .where(SYNC_CONNECTION_ID.eq(cid)
                .and(SYNC_OWNER.eq(owner))
                .and(SYNC_STATUS.eq(IntegrationConnectionCodes.SYNC_ACCEPTED)))
            .orderBy(SYNC_CREATED_AT.asc())
            .limit(limit)
            .fetch(this::toSyncJob);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncJob> listAcceptedSyncJobs(int limit) {
        if (limit < 1 || limit > 500)
            throw new IllegalArgumentException("limit must be 1..500");
        return dsl.selectFrom(SYNC)
            .where(SYNC_STATUS.eq(IntegrationConnectionCodes.SYNC_ACCEPTED))
            .orderBy(SYNC_CREATED_AT.asc())
            .limit(limit)
            .fetch(this::toSyncJob);
    }

    @Override
    @Transactional
    public SyncJob markSyncCompleted(String jobId, String ownerAppCode, long expectedRevision) {
        return transitionSyncJob(jobId, ownerAppCode, expectedRevision,
            IntegrationConnectionCodes.SYNC_ACCEPTED, IntegrationConnectionCodes.SYNC_COMPLETED);
    }

    @Override
    @Transactional
    public SyncJob markSyncFailed(String jobId, String ownerAppCode, long expectedRevision) {
        return transitionSyncJob(jobId, ownerAppCode, expectedRevision,
            IntegrationConnectionCodes.SYNC_ACCEPTED, IntegrationConnectionCodes.SYNC_FAILED);
    }

    @Override
    @Transactional
    public SyncJob finishSyncWithHttp(String jobId, String ownerAppCode, long expectedRevision,
                                      String toStatus, int httpStatus, String responseJson) {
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
        int updated = dsl.update(SYNC)
            .set(SYNC_STATUS, toStatus)
            .set(SYNC_HTTP_STATUS, httpStatus)
            .set(SYNC_RESPONSE, JSONB.valueOf(response))
            .set(SYNC_REVISION, expectedRevision + 1)
            .set(SYNC_UPDATED_AT, currentOffsetDateTime())
            .where(SYNC_JOB_ID.eq(jid)
                .and(SYNC_OWNER.eq(owner))
                .and(SYNC_STATUS.eq(IntegrationConnectionCodes.SYNC_ACCEPTED))
                .and(SYNC_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Sync job revision mismatch or not ACCEPTED");
        return findSyncJob(jid, owner).orElseThrow();
    }

    @Override
    @Transactional
    public SyncJob finishInboundSyncMapped(String jobId, String ownerAppCode, long expectedRevision,
                                           String responseJson) {
        String jid = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        String response = requireResponseObject(responseJson);
        int updated = dsl.update(SYNC)
            .set(SYNC_STATUS, IntegrationConnectionCodes.SYNC_COMPLETED)
            .set(SYNC_RESPONSE, JSONB.valueOf(response))
            .set(SYNC_REVISION, expectedRevision + 1)
            .set(SYNC_UPDATED_AT, currentOffsetDateTime())
            .where(SYNC_JOB_ID.eq(jid)
                .and(SYNC_OWNER.eq(owner))
                .and(SYNC_STATUS.eq(IntegrationConnectionCodes.SYNC_ACCEPTED))
                .and(SYNC_DIRECTION.eq(IntegrationConnectionCodes.SYNC_DIRECTION_INBOUND))
                .and(SYNC_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Sync job revision mismatch, not ACCEPTED, or not INBOUND");
        return findSyncJob(jid, owner).orElseThrow();
    }

    private SyncJob transitionSyncJob(
        String jobId,
        String ownerAppCode,
        long expectedRevision,
        String fromStatus,
        String toStatus
    ) {
        String jid = requireJobId(jobId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        int updated = dsl.update(SYNC)
            .set(SYNC_STATUS, toStatus)
            .set(SYNC_REVISION, expectedRevision + 1)
            .set(SYNC_UPDATED_AT, currentOffsetDateTime())
            .where(SYNC_JOB_ID.eq(jid)
                .and(SYNC_OWNER.eq(owner))
                .and(SYNC_STATUS.eq(fromStatus))
                .and(SYNC_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Sync job revision mismatch or not in " + fromStatus);
        return findSyncJob(jid, owner).orElseThrow();
    }

    @Override
    @Transactional
    public SyncResourceTemplate createSyncResource(String connectionId, String ownerAppCode,
                                                   String resourceType, String method, String path,
                                                   String headersJson, String queryJson) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        String httpMethod = requireHttpMethod(method);
        String httpPath = requireHttpPath(path);
        String headers = requireJsonObject(headersJson, "headersJson");
        String query = requireJsonObject(queryJson, "queryJson");
        if (findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        if (dsl.fetchExists(dsl.selectOne().from(SYNC_RESOURCE)
            .where(SYNC_RESOURCE_CONNECTION_ID.eq(cid)
                .and(SYNC_RESOURCE_OWNER.eq(owner))
                .and(SYNC_RESOURCE_TYPE_COL.eq(resource)))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sync resource template already exists");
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

    @Override
    @Transactional
    public SyncResourceTemplate updateSyncResource(String connectionId, String ownerAppCode,
                                                   String resourceType, String method, String path,
                                                   String headersJson, String queryJson,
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
        if (findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        int updated = dsl.update(SYNC_RESOURCE)
            .set(SYNC_RESOURCE_METHOD, httpMethod)
            .set(SYNC_RESOURCE_PATH, httpPath)
            .set(SYNC_RESOURCE_HEADERS, JSONB.valueOf(headers))
            .set(SYNC_RESOURCE_QUERY, JSONB.valueOf(query))
            .set(SYNC_RESOURCE_REVISION, expectedRevision + 1)
            .set(SYNC_RESOURCE_UPDATED_AT, currentOffsetDateTime())
            .where(SYNC_RESOURCE_CONNECTION_ID.eq(cid)
                .and(SYNC_RESOURCE_OWNER.eq(owner))
                .and(SYNC_RESOURCE_TYPE_COL.eq(resource))
                .and(SYNC_RESOURCE_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Sync resource template revision mismatch or missing");
        return findSyncResource(cid, owner, resource).orElseThrow();
    }

    @Override
    @Transactional
    public void deleteSyncResource(String connectionId, String ownerAppCode, String resourceType,
                                   long expectedRevision) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        rejectCatalogDeleteWithAcceptedSync(cid, owner, resource);
        int deleted = dsl.deleteFrom(SYNC_RESOURCE)
            .where(SYNC_RESOURCE_CONNECTION_ID.eq(cid)
                .and(SYNC_RESOURCE_OWNER.eq(owner))
                .and(SYNC_RESOURCE_TYPE_COL.eq(resource))
                .and(SYNC_RESOURCE_REVISION.eq(expectedRevision)))
            .execute();
        if (deleted != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Sync resource template revision mismatch or missing");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncResourceTemplate> findSyncResource(String connectionId, String ownerAppCode,
                                                           String resourceType) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        return Optional.ofNullable(dsl.selectFrom(SYNC_RESOURCE)
                .where(SYNC_RESOURCE_CONNECTION_ID.eq(cid)
                    .and(SYNC_RESOURCE_OWNER.eq(owner))
                    .and(SYNC_RESOURCE_TYPE_COL.eq(resource)))
                .fetchOne())
            .map(this::toSyncResource);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncResourceTemplate> listSyncResources(String connectionId, String ownerAppCode,
                                                        int limit) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        return dsl.selectFrom(SYNC_RESOURCE)
            .where(SYNC_RESOURCE_CONNECTION_ID.eq(cid).and(SYNC_RESOURCE_OWNER.eq(owner)))
            .orderBy(SYNC_RESOURCE_CREATED_AT.asc())
            .limit(limit)
            .fetch(this::toSyncResource);
    }

    @Override
    @Transactional
    public SyncMapping createSyncMapping(String connectionId, String ownerAppCode, String resourceType,
                                         String specJson) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        String spec = requireJsonObject(specJson, "specJson");
        if (findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        if (dsl.fetchExists(dsl.selectOne().from(SYNC_MAPPING)
            .where(SYNC_MAPPING_CONNECTION_ID.eq(cid)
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

    @Override
    @Transactional
    public SyncMapping updateSyncMapping(String connectionId, String ownerAppCode, String resourceType,
                                         String specJson, long expectedRevision) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        String spec = requireJsonObject(specJson, "specJson");
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        if (findActive(cid, owner).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId not found or inactive");
        int updated = dsl.update(SYNC_MAPPING)
            .set(SYNC_MAPPING_SPEC, JSONB.valueOf(spec))
            .set(SYNC_MAPPING_REVISION, expectedRevision + 1)
            .set(SYNC_MAPPING_UPDATED_AT, currentOffsetDateTime())
            .where(SYNC_MAPPING_CONNECTION_ID.eq(cid)
                .and(SYNC_MAPPING_OWNER.eq(owner))
                .and(SYNC_MAPPING_RESOURCE_TYPE.eq(resource))
                .and(SYNC_MAPPING_REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Sync mapping revision mismatch or missing");
        return findSyncMapping(cid, owner, resource).orElseThrow();
    }

    @Override
    @Transactional
    public void deleteSyncMapping(String connectionId, String ownerAppCode, String resourceType,
                                  long expectedRevision) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        if (expectedRevision < 1)
            throw new IllegalArgumentException("expectedRevision must be positive");
        rejectCatalogDeleteWithAcceptedSync(cid, owner, resource);
        int deleted = dsl.deleteFrom(SYNC_MAPPING)
            .where(SYNC_MAPPING_CONNECTION_ID.eq(cid)
                .and(SYNC_MAPPING_OWNER.eq(owner))
                .and(SYNC_MAPPING_RESOURCE_TYPE.eq(resource))
                .and(SYNC_MAPPING_REVISION.eq(expectedRevision)))
            .execute();
        if (deleted != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Sync mapping revision mismatch or missing");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<SyncMapping> findSyncMapping(String connectionId, String ownerAppCode,
                                                 String resourceType) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        String resource = requireResourceType(resourceType);
        return Optional.ofNullable(dsl.selectFrom(SYNC_MAPPING)
                .where(SYNC_MAPPING_CONNECTION_ID.eq(cid)
                    .and(SYNC_MAPPING_OWNER.eq(owner))
                    .and(SYNC_MAPPING_RESOURCE_TYPE.eq(resource)))
                .fetchOne())
            .map(this::toSyncMapping);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SyncMapping> listSyncMappings(String connectionId, String ownerAppCode, int limit) {
        String cid = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        if (limit < 1 || limit > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be between 1 and 200");
        return dsl.selectFrom(SYNC_MAPPING)
            .where(SYNC_MAPPING_CONNECTION_ID.eq(cid).and(SYNC_MAPPING_OWNER.eq(owner)))
            .orderBy(SYNC_MAPPING_CREATED_AT.asc())
            .limit(limit)
            .fetch(this::toSyncMapping);
    }

    private void rejectCatalogDeleteWithAcceptedSync(String connectionId, String ownerAppCode,
                                                     String resourceType) {
        boolean hasAccepted = dsl.fetchExists(dsl.selectOne().from(SYNC)
            .where(SYNC_CONNECTION_ID.eq(connectionId)
                .and(SYNC_OWNER.eq(ownerAppCode))
                .and(SYNC_RESOURCE_TYPE.eq(resourceType))
                .and(SYNC_STATUS.eq(IntegrationConnectionCodes.SYNC_ACCEPTED))));
        if (hasAccepted)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Sync catalog has ACCEPTED Sync work");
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

    private FwPluginIntegrationConnectionRecord requireActiveForUpdate(
        String id, String owner, long expectedRevision
    ) {
        if (expectedRevision < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        FwPluginIntegrationConnectionRecord row = dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE.eq(owner)))
            .forUpdate()
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection not found");
        if (!IntegrationConnectionCodes.STATUS_ACTIVE.equals(row.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection is not active");
        if (row.getRevision() != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection revision conflict");
        return row;
    }

    private Connection toView(FwPluginIntegrationConnectionRecord row) {
        return new Connection(
            row.getConnectionId(),
            row.getConnectorId(),
            row.getDisplayName(),
            row.getSecretRef(),
            row.getOwnerAppCode(),
            loadConfigJson(row.getConnectionId(), row.getOwnerAppCode()),
            row.getStatus(),
            row.getRevision(),
            row.getCreatedAt(),
            row.getUpdatedAt());
    }

    private String loadConfigJson(String connectionId, String ownerAppCode) {
        JSONB value = dsl.select(CONNECTION_CONFIG_JSON)
            .from(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(connectionId)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE.eq(ownerAppCode)))
            .fetchOne(CONNECTION_CONFIG_JSON);
        if (value == null || value.data() == null || value.data().isBlank())
            return "{}";
        return value.data();
    }

    private static String normalizeConfigJson(String configJson) {
        if (configJson == null || configJson.isBlank())
            return "{}";
        String json = configJson.trim();
        if (!json.startsWith("{") || !json.endsWith("}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "configJson must be a JSON object");
        if (json.length() > 8_192)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "configJson is too large");
        return json;
    }

    private static String requireConnectionId(String connectionId) {
        if (connectionId == null || connectionId.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId is required");
        String id = connectionId.trim();
        if (!CONNECTION_ID.matcher(id).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectionId is invalid");
        return id;
    }

    private static String requireConnectorId(String connectorId) {
        if (connectorId == null || connectorId.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectorId is required");
        String id = connectorId.trim().toLowerCase(Locale.ROOT);
        if (!CONNECTOR_ID.matcher(id).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "connectorId is invalid");
        return id;
    }

    private static String requireDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayName is required");
        String name = displayName.trim();
        if (name.length() > 200)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "displayName is too long");
        return name;
    }

    /** ADR-0167: AppScope 绑定时强制本 App；未绑定须显式 owner。 */
    private static String requireOwnerAppCode(String ownerAppCode) {
        try {
            return AppScope.resolveOwnerAppCode(ownerAppCode);
        } catch (AppScope.AppScopeRequiredException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        } catch (AppScope.AppScopeMismatchException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    private static String resolveOwnerFilter(String ownerAppCode) {
        if (AppScope.isBound())
            return requireOwnerAppCode(ownerAppCode);
        if (ownerAppCode == null || ownerAppCode.isBlank())
            return null;
        return ownerAppCode.trim();
    }

    private static String requireEventId(String eventId) {
        if (eventId == null || eventId.isBlank() || !EVENT_ID.matcher(eventId.trim()).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "eventId is invalid");
        return eventId.trim();
    }

    private static String requireJobId(String jobId) {
        if (jobId == null || jobId.isBlank() || !JOB_ID.matcher(jobId.trim()).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "jobId is invalid");
        return jobId.trim();
    }

    private static String requireDirection(String direction) {
        if (direction == null || direction.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "direction is required");
        String value = direction.trim().toUpperCase(Locale.ROOT);
        if (!IntegrationConnectionCodes.SYNC_DIRECTION_INBOUND.equals(value)
            && !IntegrationConnectionCodes.SYNC_DIRECTION_OUTBOUND.equals(value))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "direction must be INBOUND or OUTBOUND");
        return value;
    }

    private static String requireResourceType(String resourceType) {
        if (resourceType == null || resourceType.isBlank()
            || !RESOURCE_TYPE.matcher(resourceType.trim()).matches())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "resourceType is invalid");
        return resourceType.trim();
    }

    private static String requireHttpMethod(String method) {
        if (method == null || method.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "method is required");
        String value = method.trim().toUpperCase(Locale.ROOT);
        if (!IntegrationConnectionCodes.SYNC_HTTP_GET.equals(value)
            && !IntegrationConnectionCodes.SYNC_HTTP_POST.equals(value)
            && !IntegrationConnectionCodes.SYNC_HTTP_PUT.equals(value)
            && !IntegrationConnectionCodes.SYNC_HTTP_PATCH.equals(value)
            && !IntegrationConnectionCodes.SYNC_HTTP_DELETE.equals(value))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "method must be GET, POST, PUT, PATCH, or DELETE");
        return value;
    }

    private static String requireHttpPath(String path) {
        if (path == null || path.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is required");
        String value = path.trim();
        if (!value.startsWith("/"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path must start with /");
        if (value.contains("://") || value.startsWith("//"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "path must not include a scheme or authority");
        if (value.length() > 512)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "path is too long");
        for (String segment : value.split("/")) {
            if ("..".equals(segment))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "path must not contain .. segments");
        }
        return value;
    }

    private static String requireJsonObject(String value, String field) {
        if (value == null || value.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " is required");
        String json = value.trim();
        if (!json.startsWith("{") || !json.endsWith("}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " must be a JSON object");
        return json;
    }

    private static String requireResponseObject(String value) {
        return requireJsonObject(value, "responseJson");
    }
}
