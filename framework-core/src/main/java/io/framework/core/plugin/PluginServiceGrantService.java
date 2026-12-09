package io.framework.core.plugin;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;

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
        if (dsl.fetchOne("SELECT 1 FROM fw_plugin_installation WHERE plugin_id=?", pluginId) == null)
            throw new IllegalArgumentException("Plugin installation does not exist: " + pluginId);
        if (!registry.isRegistered(serviceId, contractVersion))
            throw new IllegalArgumentException("Framework service/version is not registered: " + serviceId);
        int inserted = dsl.execute("""
            INSERT INTO fw_plugin_service_grant
                (plugin_id, service_id, contract_version, status, granted_at)
            VALUES (?, ?, ?, 'GRANTED', CURRENT_TIMESTAMP)
            ON CONFLICT (plugin_id, service_id) DO NOTHING
            """, pluginId, serviceId, contractVersion);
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
        if (!"REVOKED".equals(current.status()))
            throw new PluginServiceGrantConflictException("Only a revoked grant can be reactivated");
        int updated = dsl.execute("""
            UPDATE fw_plugin_service_grant
            SET contract_version=?, status='GRANTED', granted_at=CURRENT_TIMESTAMP,
                revoked_at=NULL, revision=revision+1, updated_at=CURRENT_TIMESTAMP
            WHERE plugin_id=? AND service_id=? AND revision=? AND status='REVOKED'
            """, contractVersion, pluginId, serviceId, expectedRevision);
        if (updated != 1)
            throw new PluginServiceGrantConflictException("Plugin service grant changed concurrently");
        return findRequired(pluginId, serviceId);
    }

    @Transactional
    public Grant revoke(String pluginId, String serviceId, long expectedRevision) {
        Grant current = findRequiredForUpdate(pluginId, serviceId);
        if (current.revision() != expectedRevision)
            throw new PluginServiceGrantConflictException("Plugin service grant revision conflict");
        if (!"GRANTED".equals(current.status()))
            throw new PluginServiceGrantConflictException("Only an active grant can be revoked");
        int updated = dsl.execute("""
            UPDATE fw_plugin_service_grant
            SET status='REVOKED', revoked_at=CURRENT_TIMESTAMP,
                revision=revision+1, updated_at=CURRENT_TIMESTAMP
            WHERE plugin_id=? AND service_id=? AND revision=? AND status='GRANTED'
            """, pluginId, serviceId, expectedRevision);
        if (updated != 1)
            throw new PluginServiceGrantConflictException("Plugin service grant changed concurrently");
        return findRequired(pluginId, serviceId);
    }

    @Transactional(readOnly = true)
    public boolean isGranted(String pluginId, String serviceId, String contractVersion) {
        return dsl.fetchOne("""
            SELECT 1 FROM fw_plugin_service_grant
            WHERE plugin_id=? AND service_id=? AND contract_version=? AND status='GRANTED'
            """, pluginId, serviceId, contractVersion) != null;
    }

    @Transactional(readOnly = true)
    public Grant findRequired(String pluginId, String serviceId) {
        var row = dsl.fetchOne("""
            SELECT plugin_id, service_id, contract_version, status, revision,
                   granted_at, revoked_at, updated_at
            FROM fw_plugin_service_grant WHERE plugin_id=? AND service_id=?
            """, pluginId, serviceId);
        if (row == null) throw new PluginServiceGrantNotFoundException(pluginId, serviceId);
        return map(row);
    }

    private Grant findRequiredForUpdate(String pluginId, String serviceId) {
        var row = dsl.fetchOne("""
            SELECT plugin_id, service_id, contract_version, status, revision,
                   granted_at, revoked_at, updated_at
            FROM fw_plugin_service_grant WHERE plugin_id=? AND service_id=? FOR UPDATE
            """, pluginId, serviceId);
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
        return new Grant(row.get("plugin_id", String.class), row.get("service_id", String.class),
            row.get("contract_version", String.class), row.get("status", String.class),
            row.get("revision", Long.class), row.get("granted_at", OffsetDateTime.class),
            row.get("revoked_at", OffsetDateTime.class), row.get("updated_at", OffsetDateTime.class));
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
