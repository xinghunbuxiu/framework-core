package io.framework.core.plugin;

import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Set;

/**
 * Durable plugin installation state machine.
 *
 * Runtime objects and Gate registrations are deliberately not stored here.
 * Every transition is revision-guarded so concurrent lifecycle commands cannot
 * silently overwrite one another.
 */
@Service
public class PluginInstallationService {
    private static final Map<String, Set<String>> TRANSITIONS = Map.of(
        "STAGED", Set.of("PROVISIONED", "FAILED", "UNINSTALLING"),
        "PROVISIONED", Set.of("STARTED", "FAILED", "UNINSTALLING"),
        "STARTED", Set.of("ACTIVE", "FAILED", "UNINSTALLING"),
        "ACTIVE", Set.of("DISABLING", "FAILED", "UNINSTALLING"),
        "DISABLING", Set.of("DISABLED", "FAILED", "UNINSTALLING"),
        "DISABLED", Set.of("STARTED", "FAILED", "UNINSTALLING"),
        "FAILED", Set.of("UNINSTALLING"),
        "UNINSTALLING", Set.of()
    );

    private final DSLContext dsl;

    public PluginInstallationService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public Installation registerStaged(String pluginId, String pluginVersion,
                                       String artifactSha256, String artifactKey) {
        validateIdentity(pluginId, pluginVersion, artifactSha256, artifactKey);
        int inserted = dsl.execute("""
            INSERT INTO fw_plugin_installation
                (plugin_id, plugin_version, artifact_sha256, artifact_key, status)
            VALUES (?, ?, ?, ?, 'STAGED')
            ON CONFLICT (plugin_id) DO NOTHING
            """, pluginId, pluginVersion, artifactSha256, artifactKey);
        if (inserted != 1) {
            throw new PluginInstallationConflictException(
                "Plugin already has an installation record: " + pluginId);
        }
        return findRequired(pluginId);
    }

    @Transactional
    public Installation transition(String pluginId, String targetStatus,
                                   long expectedRevision) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");
        if (targetStatus == null || targetStatus.isBlank())
            throw new IllegalArgumentException("targetStatus is required");
        Installation current = findRequiredForUpdate(pluginId);
        if (current.revision() != expectedRevision)
            throw new PluginInstallationConflictException("Plugin installation revision conflict");
        if (!TRANSITIONS.getOrDefault(current.status(), Set.of()).contains(targetStatus))
            throw new PluginInstallationConflictException(
                "Illegal plugin installation transition: " + current.status() + " -> " + targetStatus);
        int updated = dsl.execute("""
            UPDATE fw_plugin_installation
            SET status=?, failure_code=NULL, revision=revision+1, updated_at=CURRENT_TIMESTAMP,
                installed_at=CASE WHEN ?='ACTIVE' THEN CURRENT_TIMESTAMP ELSE installed_at END
            WHERE plugin_id=? AND revision=? AND status=?
            """, targetStatus, targetStatus, pluginId, expectedRevision, current.status());
        if (updated != 1)
            throw new PluginInstallationConflictException("Plugin installation changed concurrently");
        return findRequired(pluginId);
    }

    @Transactional
    public Installation fail(String pluginId, String failureCode, long expectedRevision) {
        if (failureCode == null || !failureCode.matches("[A-Z][A-Z0-9_]{1,79}"))
            throw new IllegalArgumentException("failureCode must be a stable uppercase code");
        Installation current = findRequiredForUpdate(pluginId);
        if (current.revision() != expectedRevision)
            throw new PluginInstallationConflictException("Plugin installation revision conflict");
        if (!TRANSITIONS.getOrDefault(current.status(), Set.of()).contains("FAILED"))
            throw new PluginInstallationConflictException(
                "Plugin installation cannot fail from state: " + current.status());
        int updated = dsl.execute("""
            UPDATE fw_plugin_installation
            SET status='FAILED', failure_code=?, revision=revision+1, updated_at=CURRENT_TIMESTAMP
            WHERE plugin_id=? AND revision=? AND status=?
            """, failureCode, pluginId, expectedRevision, current.status());
        if (updated != 1)
            throw new PluginInstallationConflictException("Plugin installation changed concurrently");
        return findRequired(pluginId);
    }

    @Transactional(readOnly = true)
    public Installation findRequired(String pluginId) {
        var row = dsl.fetchOne("""
            SELECT plugin_id, plugin_version, artifact_sha256, artifact_key,
                   status, failure_code, revision, installed_at, updated_at
            FROM fw_plugin_installation WHERE plugin_id=?
            """, pluginId);
        if (row == null) throw new PluginInstallationNotFoundException(pluginId);
        return map(row);
    }

    @Transactional(readOnly = true)
    public java.util.List<Installation> findByStatus(String status) {
        if (status == null || !Set.of(
            "STAGED", "PROVISIONED", "STARTED", "ACTIVE", "DISABLING",
            "DISABLED", "UNINSTALLING", "FAILED").contains(status))
            throw new IllegalArgumentException("Unknown plugin installation status");
        return dsl.fetch("""
            SELECT plugin_id, plugin_version, artifact_sha256, artifact_key,
                   status, failure_code, revision, installed_at, updated_at
            FROM fw_plugin_installation
            WHERE status=?
            ORDER BY plugin_id
            """, status).map(this::map);
    }

    private Installation findRequiredForUpdate(String pluginId) {
        var row = dsl.fetchOne("""
            SELECT plugin_id, plugin_version, artifact_sha256, artifact_key,
                   status, failure_code, revision, installed_at, updated_at
            FROM fw_plugin_installation WHERE plugin_id=? FOR UPDATE
            """, pluginId);
        if (row == null) throw new PluginInstallationNotFoundException(pluginId);
        return map(row);
    }

    private void validateIdentity(String pluginId, String pluginVersion,
                                  String artifactSha256, String artifactKey) {
        if (pluginId == null || !pluginId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+$"))
            throw new IllegalArgumentException("Invalid pluginId");
        SemanticVersion.parse(pluginVersion);
        if (artifactSha256 == null || !artifactSha256.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid artifact SHA-256");
        if (artifactKey == null || !artifactKey.equals(artifactSha256 + ".jar"))
            throw new IllegalArgumentException("artifactKey must match the installation SHA-256 content address");
    }

    private Installation map(org.jooq.Record row) {
        return new Installation(
            row.get("plugin_id", String.class),
            row.get("plugin_version", String.class),
            row.get("artifact_sha256", String.class),
            row.get("artifact_key", String.class),
            row.get("status", String.class),
            row.get("failure_code", String.class),
            row.get("revision", Long.class),
            row.get("installed_at", java.time.OffsetDateTime.class),
            row.get("updated_at", java.time.OffsetDateTime.class)
        );
    }

    public record Installation(String pluginId, String pluginVersion, String artifactSha256,
                               String artifactKey, String status, String failureCode,
                               long revision, java.time.OffsetDateTime installedAt,
                               java.time.OffsetDateTime updatedAt) {}

    public static class PluginInstallationConflictException extends RuntimeException {
        public PluginInstallationConflictException(String message) { super(message); }
    }

    public static class PluginInstallationNotFoundException extends RuntimeException {
        public PluginInstallationNotFoundException(String pluginId) {
            super("Plugin installation not found: " + pluginId);
        }
    }
}
