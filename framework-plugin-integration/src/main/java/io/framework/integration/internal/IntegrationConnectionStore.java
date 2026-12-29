package io.framework.integration.internal;

import static io.framework.integration.internal.IntegrationConnectionRules.normalizeConfigJson;
import static io.framework.integration.internal.IntegrationConnectionRules.requireConnectionId;
import static io.framework.integration.internal.IntegrationConnectionRules.requireConnectorId;
import static io.framework.integration.internal.IntegrationConnectionRules.requireDisplayName;
import static io.framework.integration.internal.IntegrationConnectionRules.requireOwnerAppCode;
import static io.framework.integration.internal.IntegrationConnectionRules.resolveOwnerFilter;
import static io.framework.integration.internal.IntegrationConnectionTables.CONNECTION;
import static io.framework.integration.internal.IntegrationConnectionTables.CONNECTION_CONFIG_JSON;
import static io.framework.integration.internal.IntegrationConnectionTables.C_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.C_CONNECTOR_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.C_CREATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.C_DISPLAY_NAME;
import static io.framework.integration.internal.IntegrationConnectionTables.C_OWNER_APP_CODE;
import static io.framework.integration.internal.IntegrationConnectionTables.C_REVISION;
import static io.framework.integration.internal.IntegrationConnectionTables.C_SECRET_REF;
import static io.framework.integration.internal.IntegrationConnectionTables.C_STATUS;
import static io.framework.integration.internal.IntegrationConnectionTables.C_UPDATED_AT;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_OWNER;
import static io.framework.integration.internal.IntegrationConnectionTables.SYNC_STATUS;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_CONNECTION_ID;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_OWNER;
import static io.framework.integration.internal.IntegrationConnectionTables.WEBHOOK_STATUS;
import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.api.integration.IntegrationConnectionAccess.Connection;
import io.framework.api.secret.SecretHandles;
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

/** Owner-scoped connection catalog persistence and lifecycle checks. */
@Service
public class IntegrationConnectionStore {

    private final DSLContext dsl;

    public IntegrationConnectionStore(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public Connection create(
            String connectionId,
            String connectorId,
            String displayName,
            String secretRef,
            String ownerAppCode,
            String configJson) {
        String id = requireConnectionId(connectionId);
        String connector = requireConnectorId(connectorId);
        String name = requireDisplayName(displayName);
        String owner = requireOwnerAppCode(ownerAppCode);
        String handle = SecretHandles.requireHandle(secretRef, "secretRef");
        String config = normalizeConfigJson(configJson);
        if (dsl.fetchExists(CONNECTION, C_CONNECTION_ID.eq(id).and(C_OWNER_APP_CODE.eq(owner))))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection already exists");
        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(CONNECTION)
                .set(C_CONNECTION_ID, id)
                .set(C_CONNECTOR_ID, connector)
                .set(C_DISPLAY_NAME, name)
                .set(C_SECRET_REF, handle)
                .set(C_OWNER_APP_CODE, owner)
                .set(CONNECTION_CONFIG_JSON, JSONB.valueOf(config))
                .set(C_STATUS, IntegrationConnectionCodes.STATUS_ACTIVE)
                .set(C_REVISION, 1L)
                .set(C_CREATED_AT, now)
                .set(C_UPDATED_AT, now)
                .execute();
        return findActive(id, owner).orElseThrow();
    }

    @Transactional
    public Connection update(
            String connectionId,
            String displayName,
            String secretRef,
            String configJson,
            long expectedRevision,
            String ownerAppCode) {
        String id = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        String name = requireDisplayName(displayName);
        String handle = SecretHandles.requireHandle(secretRef, "secretRef");
        String config = normalizeConfigJson(configJson);
        int updated =
                dsl.update(CONNECTION)
                        .set(C_DISPLAY_NAME, name)
                        .set(C_SECRET_REF, handle)
                        .set(CONNECTION_CONFIG_JSON, JSONB.valueOf(config))
                        .set(C_REVISION, expectedRevision + 1)
                        .set(C_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                C_CONNECTION_ID
                                        .eq(id)
                                        .and(C_OWNER_APP_CODE.eq(owner))
                                        .and(C_STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE))
                                        .and(C_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection revision conflict");
        return findActive(id, owner).orElseThrow();
    }

    @Transactional
    public Connection delete(String connectionId, long expectedRevision, String ownerAppCode) {
        String id = requireConnectionId(connectionId);
        String owner = requireOwnerAppCode(ownerAppCode);
        requireActiveForUpdate(id, owner, expectedRevision);
        boolean hasAcceptedWebhook =
                dsl.fetchExists(
                        dsl.selectOne()
                                .from(WEBHOOK)
                                .where(
                                        WEBHOOK_CONNECTION_ID
                                                .eq(id)
                                                .and(WEBHOOK_OWNER.eq(owner))
                                                .and(
                                                        WEBHOOK_STATUS.eq(
                                                                IntegrationConnectionCodes
                                                                        .WEBHOOK_ACCEPTED))));
        boolean hasAcceptedSync =
                dsl.fetchExists(
                        dsl.selectOne()
                                .from(SYNC)
                                .where(
                                        SYNC_CONNECTION_ID
                                                .eq(id)
                                                .and(SYNC_OWNER.eq(owner))
                                                .and(
                                                        SYNC_STATUS.eq(
                                                                IntegrationConnectionCodes
                                                                        .SYNC_ACCEPTED))));
        if (hasAcceptedWebhook || hasAcceptedSync)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Connection has ACCEPTED webhook or Sync work");
        int updated =
                dsl.update(CONNECTION)
                        .set(C_STATUS, IntegrationConnectionCodes.STATUS_DISABLED)
                        .set(C_REVISION, expectedRevision + 1)
                        .set(C_UPDATED_AT, currentOffsetDateTime())
                        .where(
                                C_CONNECTION_ID
                                        .eq(id)
                                        .and(C_OWNER_APP_CODE.eq(owner))
                                        .and(C_STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE))
                                        .and(C_REVISION.eq(expectedRevision)))
                        .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection revision conflict");
        Record row =
                dsl.selectFrom(CONNECTION)
                        .where(C_CONNECTION_ID.eq(id).and(C_OWNER_APP_CODE.eq(owner)))
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection not found");
        return toView(row);
    }

    @Transactional(readOnly = true)
    public List<Connection> listActive() {
        return listActive(null);
    }

    @Transactional(readOnly = true)
    public List<Connection> listActive(String ownerAppCode) {
        var condition = C_STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE);
        String ownerFilter = resolveOwnerFilter(ownerAppCode);
        if (ownerFilter != null) condition = condition.and(C_OWNER_APP_CODE.eq(ownerFilter));
        return dsl.selectFrom(CONNECTION)
                .where(condition)
                .orderBy(C_CONNECTION_ID.asc())
                .fetch(this::toView);
    }

    @Transactional(readOnly = true)
    public Optional<Connection> findActive(String connectionId) {
        String id = requireConnectionId(connectionId);
        // ADR-0164: connectionId is APP-local; id-only is ambiguous when multiple owners share the
        // name.
        var rows =
                dsl.selectFrom(CONNECTION)
                        .where(
                                C_CONNECTION_ID
                                        .eq(id)
                                        .and(C_STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE)))
                        .fetch(this::toView);
        if (rows.size() != 1) return Optional.empty();
        return Optional.of(rows.get(0));
    }

    @Transactional(readOnly = true)
    public Optional<Connection> findActive(String connectionId, String ownerAppCode) {
        if (ownerAppCode == null || ownerAppCode.isBlank()) return Optional.empty();
        String id = requireConnectionId(connectionId);
        String owner = ownerAppCode.trim();
        Record row =
                dsl.selectFrom(CONNECTION)
                        .where(
                                C_CONNECTION_ID
                                        .eq(id)
                                        .and(C_OWNER_APP_CODE.eq(owner))
                                        .and(C_STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE)))
                        .fetchOne();
        return Optional.ofNullable(row).map(this::toView);
    }

    private Record requireActiveForUpdate(String id, String owner, long expectedRevision) {
        if (expectedRevision < 1)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        Record row =
                dsl.selectFrom(CONNECTION)
                        .where(C_CONNECTION_ID.eq(id).and(C_OWNER_APP_CODE.eq(owner)))
                        .forUpdate()
                        .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection not found");
        if (!IntegrationConnectionCodes.STATUS_ACTIVE.equals(row.get(C_STATUS)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection is not active");
        if (row.get(C_REVISION) != expectedRevision)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection revision conflict");
        return row;
    }

    private Connection toView(Record row) {
        return new Connection(
                row.get(C_CONNECTION_ID),
                row.get(C_CONNECTOR_ID),
                row.get(C_DISPLAY_NAME),
                row.get(C_SECRET_REF),
                row.get(C_OWNER_APP_CODE),
                loadConfigJson(row.get(C_CONNECTION_ID), row.get(C_OWNER_APP_CODE)),
                row.get(C_STATUS),
                row.get(C_REVISION),
                row.get(C_CREATED_AT),
                row.get(C_UPDATED_AT));
    }

    private String loadConfigJson(String connectionId, String ownerAppCode) {
        JSONB value =
                dsl.select(CONNECTION_CONFIG_JSON)
                        .from(CONNECTION)
                        .where(
                                C_CONNECTION_ID
                                        .eq(connectionId)
                                        .and(C_OWNER_APP_CODE.eq(ownerAppCode)))
                        .fetchOne(CONNECTION_CONFIG_JSON);
        if (value == null || value.data().isBlank()) return "{}";
        return value.data();
    }
}
