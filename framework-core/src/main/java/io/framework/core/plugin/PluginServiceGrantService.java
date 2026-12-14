package io.framework.core.plugin;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

import static io.framework.core.plugin.PluginTables.GRANT;
import static io.framework.core.plugin.PluginTables.GRANT_CONTRACT_VERSION;
import static io.framework.core.plugin.PluginTables.GRANT_GRANTED_AT;
import static io.framework.core.plugin.PluginTables.GRANT_PLUGIN_ID;
import static io.framework.core.plugin.PluginTables.GRANT_REVISION;
import static io.framework.core.plugin.PluginTables.GRANT_REVOKED_AT;
import static io.framework.core.plugin.PluginTables.GRANT_SERVICE_ID;
import static io.framework.core.plugin.PluginTables.GRANT_STATUS;
import static io.framework.core.plugin.PluginTables.GRANT_UPDATED_AT;
import static io.framework.core.plugin.PluginTables.INSTALLATION;
import static io.framework.core.plugin.PluginTables.INSTALLATION_PLUGIN_ID;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

/**
 * Durable platform-owned grants. Manifest declarations are checked separately
 * at runtime and never create or modify a grant.
 */
@Service
public class PluginServiceGrantService {
    private final DSLContext dsl;
    private final PluginServiceRegistry registry;

    public PluginServiceGrantService(DSLContext dsl, PluginServiceRegistry registry) {
        this.dsl = dsl;
        this.registry = registry;
    }

    @Transactional
    public Grant grant(String pluginId, String serviceId, String contractVersion) {
        validate(pluginId, serviceId, contractVersion);
        if (!dsl.fetchExists(selectOne().from(INSTALLATION).where(INSTALLATION_PLUGIN_ID.eq(pluginId))))
            throw new IllegalArgumentException("Plugin installation does not exist: " + pluginId);
        if (!registry.isRegistered(serviceId, contractVersion))
            throw new IllegalArgumentException("Framework service/version is not registered: " + serviceId);
        int inserted = dsl.insertInto(GRANT)
            .columns(GRANT_PLUGIN_ID, GRANT_SERVICE_ID, GRANT_CONTRACT_VERSION,
                GRANT_STATUS, GRANT_GRANTED_AT)
            .values(
                val(pluginId), val(serviceId), val(contractVersion),
                val(PluginServiceGrantStatus.GRANTED.code()), currentOffsetDateTime())
            .onConflict(GRANT_PLUGIN_ID, GRANT_SERVICE_ID)
            .doNothing()
            .execute();
        if (inserted != 1)
            throw new PluginServiceGrantConflictException("A grant record already exists for this plugin/service");
        return findRequired(pluginId, serviceId);
    }

    @Transactional
    public Grant regrant(String pluginId, String serviceId, String contractVersion,
                         long expectedRevision) {
        validate(pluginId, serviceId, contractVersion);
        if (!registry.isRegistered(serviceId, contractVersion))
            throw new IllegalArgumentException("Framework service/version is not registered: " + serviceId);
        Grant current = findRequiredForUpdate(pluginId, serviceId);
        if (current.revision() != expectedRevision)
            throw new PluginServiceGrantConflictException("Plugin service grant revision conflict");
        if (!PluginServiceGrantStatus.REVOKED.matches(current.status()))
            throw new PluginServiceGrantConflictException("Only a revoked grant can be reactivated");
        int updated = dsl.update(GRANT)
            .set(GRANT_CONTRACT_VERSION, contractVersion)
            .set(GRANT_STATUS, PluginServiceGrantStatus.GRANTED.code())
            .set(GRANT_GRANTED_AT, currentOffsetDateTime())
            .setNull(GRANT_REVOKED_AT)
            .set(GRANT_REVISION, GRANT_REVISION.plus(1))
            .set(GRANT_UPDATED_AT, currentOffsetDateTime())
            .where(GRANT_PLUGIN_ID.eq(pluginId)
                .and(GRANT_SERVICE_ID.eq(serviceId))
                .and(GRANT_REVISION.eq(expectedRevision))
                .and(GRANT_STATUS.eq(PluginServiceGrantStatus.REVOKED.code())))
            .execute();
        if (updated != 1)
            throw new PluginServiceGrantConflictException("Plugin service grant changed concurrently");
        return findRequired(pluginId, serviceId);
    }

    @Transactional
    public Grant revoke(String pluginId, String serviceId, long expectedRevision) {
        Grant current = findRequiredForUpdate(pluginId, serviceId);
        if (current.revision() != expectedRevision)
            throw new PluginServiceGrantConflictException("Plugin service grant revision conflict");
        if (!PluginServiceGrantStatus.GRANTED.matches(current.status()))
            throw new PluginServiceGrantConflictException("Only an active grant can be revoked");
        int updated = dsl.update(GRANT)
            .set(GRANT_STATUS, PluginServiceGrantStatus.REVOKED.code())
            .set(GRANT_REVOKED_AT, currentOffsetDateTime())
            .set(GRANT_REVISION, GRANT_REVISION.plus(1))
            .set(GRANT_UPDATED_AT, currentOffsetDateTime())
            .where(GRANT_PLUGIN_ID.eq(pluginId)
                .and(GRANT_SERVICE_ID.eq(serviceId))
                .and(GRANT_REVISION.eq(expectedRevision))
                .and(GRANT_STATUS.eq(PluginServiceGrantStatus.GRANTED.code())))
            .execute();
        if (updated != 1)
            throw new PluginServiceGrantConflictException("Plugin service grant changed concurrently");
        return findRequired(pluginId, serviceId);
    }

    @Transactional(readOnly = true)
    public boolean isGranted(String pluginId, String serviceId, String contractVersion) {
        return dsl.fetchExists(selectOne()
            .from(GRANT)
            .where(GRANT_PLUGIN_ID.eq(pluginId)
                .and(GRANT_SERVICE_ID.eq(serviceId))
                .and(GRANT_CONTRACT_VERSION.eq(contractVersion))
                .and(GRANT_STATUS.eq(PluginServiceGrantStatus.GRANTED.code()))));
    }

    @Transactional(readOnly = true)
    public Grant findRequired(String pluginId, String serviceId) {
        var row = dsl.select(
                GRANT_PLUGIN_ID, GRANT_SERVICE_ID, GRANT_CONTRACT_VERSION, GRANT_STATUS,
                GRANT_REVISION, GRANT_GRANTED_AT, GRANT_REVOKED_AT, GRANT_UPDATED_AT)
            .from(GRANT)
            .where(GRANT_PLUGIN_ID.eq(pluginId).and(GRANT_SERVICE_ID.eq(serviceId)))
            .fetchOne();
        if (row == null) throw new PluginServiceGrantNotFoundException(pluginId, serviceId);
        return map(row);
    }

    private Grant findRequiredForUpdate(String pluginId, String serviceId) {
        var row = dsl.select(
                GRANT_PLUGIN_ID, GRANT_SERVICE_ID, GRANT_CONTRACT_VERSION, GRANT_STATUS,
                GRANT_REVISION, GRANT_GRANTED_AT, GRANT_REVOKED_AT, GRANT_UPDATED_AT)
            .from(GRANT)
            .where(GRANT_PLUGIN_ID.eq(pluginId).and(GRANT_SERVICE_ID.eq(serviceId)))
            .forUpdate()
            .fetchOne();
        if (row == null) throw new PluginServiceGrantNotFoundException(pluginId, serviceId);
        return map(row);
    }

    private void validate(String pluginId, String serviceId, String contractVersion) {
        if (pluginId == null || !pluginId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+$"))
            throw new IllegalArgumentException("Invalid plugin ID");
        if (serviceId == null || !serviceId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9_-]*)+$"))
            throw new IllegalArgumentException("Invalid service ID");
        SemanticVersion.parse(contractVersion);
    }

    private Grant map(org.jooq.Record row) {
        return new Grant(row.get(GRANT_PLUGIN_ID), row.get(GRANT_SERVICE_ID),
            row.get(GRANT_CONTRACT_VERSION), row.get(GRANT_STATUS),
            row.get(GRANT_REVISION), row.get(GRANT_GRANTED_AT),
            row.get(GRANT_REVOKED_AT), row.get(GRANT_UPDATED_AT));
    }

    public record Grant(String pluginId, String serviceId, String contractVersion, String status,
                        long revision, OffsetDateTime grantedAt, OffsetDateTime revokedAt,
                        OffsetDateTime updatedAt) {}

    public static class PluginServiceGrantConflictException extends RuntimeException {
        public PluginServiceGrantConflictException(String message) { super(message); }
    }

    public static class PluginServiceGrantNotFoundException extends RuntimeException {
        public PluginServiceGrantNotFoundException(String pluginId, String serviceId) {
            super("Plugin service grant not found: " + pluginId + "/" + serviceId);
        }
    }
}
