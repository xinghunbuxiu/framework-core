package io.framework.core.integration;

import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.core.jooq.Tables;
import io.framework.core.jooq.tables.records.FwPluginIntegrationConnectionRecord;
import io.framework.core.secret.SecretRefs;
import org.jooq.DSLContext;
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
 * 集成中心 CONNECTION 记录的 Host 薄存储（插件域、新 schema）。
 * 连接器目录与 secret 可用性由插件校验；Host 只校验句柄格式与持久化。
 */
@Service
public class IntegrationConnectionService implements IntegrationConnectionAccess {
    private static final Pattern CONNECTION_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z][a-z0-9_-]*)+$");
    private static final Pattern CONNECTOR_ID =
        Pattern.compile("^[a-z][a-z0-9]*([.][a-z][a-z0-9_-]*)*$");

    private final DSLContext dsl;

    public IntegrationConnectionService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    @Transactional
    public Connection create(String connectionId, String connectorId, String displayName,
                             String secretRef, String ownerAppCode) {
        String id = requireConnectionId(connectionId);
        String connector = requireConnectorId(connectorId);
        String name = requireDisplayName(displayName);
        String owner = requireOwnerAppCode(ownerAppCode);
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");

        if (dsl.fetchExists(Tables.FW_PLUGIN_INTEGRATION_CONNECTION,
            Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection already exists");

        OffsetDateTime now = OffsetDateTime.now();
        dsl.insertInto(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID, id)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTOR_ID, connector)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.DISPLAY_NAME, name)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.SECRET_REF, handle)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.OWNER_APP_CODE, owner)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS, IntegrationConnectionCodes.STATUS_ACTIVE)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION, 1L)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CREATED_AT, now)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.UPDATED_AT, now)
            .execute();
        return findActive(id).orElseThrow();
    }

    @Override
    @Transactional
    public Connection update(String connectionId, String displayName, String secretRef,
                             long expectedRevision) {
        String id = requireConnectionId(connectionId);
        FwPluginIntegrationConnectionRecord current = requireActiveForUpdate(id, expectedRevision);
        String name = requireDisplayName(displayName);
        String handle = SecretRefs.requireHandle(secretRef, "secretRef");

        int updated = dsl.update(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.DISPLAY_NAME, name)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.SECRET_REF, handle)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION, expectedRevision + 1)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.UPDATED_AT, currentOffsetDateTime())
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE))
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection revision conflict");
        return findActive(id).orElseThrow();
    }

    @Override
    @Transactional
    public Connection delete(String connectionId, long expectedRevision) {
        String id = requireConnectionId(connectionId);
        requireActiveForUpdate(id, expectedRevision);
        int updated = dsl.update(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS, IntegrationConnectionCodes.STATUS_DISABLED)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION, expectedRevision + 1)
            .set(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.UPDATED_AT, currentOffsetDateTime())
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE))
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.REVISION.eq(expectedRevision)))
            .execute();
        if (updated != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Connection revision conflict");
        FwPluginIntegrationConnectionRecord row = dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id))
            .fetchOne();
        if (row == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Connection not found");
        return toView(row);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Connection> listActive() {
        return dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE))
            .orderBy(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.asc())
            .fetch(this::toView);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Connection> findActive(String connectionId) {
        String id = requireConnectionId(connectionId);
        FwPluginIntegrationConnectionRecord row = dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id)
                .and(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.STATUS.eq(IntegrationConnectionCodes.STATUS_ACTIVE)))
            .fetchOne();
        return Optional.ofNullable(row).map(this::toView);
    }

    private FwPluginIntegrationConnectionRecord requireActiveForUpdate(String id, long expectedRevision) {
        if (expectedRevision < 1)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedRevision must be positive");
        FwPluginIntegrationConnectionRecord row = dsl.selectFrom(Tables.FW_PLUGIN_INTEGRATION_CONNECTION)
            .where(Tables.FW_PLUGIN_INTEGRATION_CONNECTION.CONNECTION_ID.eq(id))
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
            row.getStatus(),
            row.getRevision(),
            row.getCreatedAt(),
            row.getUpdatedAt());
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

    private static String requireOwnerAppCode(String ownerAppCode) {
        if (ownerAppCode == null || ownerAppCode.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ownerAppCode is required");
        return ownerAppCode.trim();
    }
}
