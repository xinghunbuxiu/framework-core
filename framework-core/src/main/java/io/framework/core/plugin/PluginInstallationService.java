package io.framework.core.plugin;

import org.jooq.DSLContext;
import org.jooq.UpdateSetMoreStep;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static io.framework.core.plugin.PluginTables.INSTALLATION;
import static io.framework.core.plugin.PluginTables.INSTALLATION_ARTIFACT_KEY;
import static io.framework.core.plugin.PluginTables.INSTALLATION_ARTIFACT_SHA256;
import static io.framework.core.plugin.PluginTables.INSTALLATION_FAILURE_CODE;
import static io.framework.core.plugin.PluginTables.INSTALLATION_INSTALLED_AT;
import static io.framework.core.plugin.PluginTables.INSTALLATION_PLUGIN_ID;
import static io.framework.core.plugin.PluginTables.INSTALLATION_PLUGIN_VERSION;
import static io.framework.core.plugin.PluginTables.INSTALLATION_REVISION;
import static io.framework.core.plugin.PluginTables.INSTALLATION_STATUS;
import static io.framework.core.plugin.PluginTables.INSTALLATION_UPDATED_AT;
import static org.jooq.impl.DSL.currentOffsetDateTime;

/**
 * Durable plugin installation state machine.
 *
 * Runtime objects and Gate registrations are deliberately not stored here.
 * Every transition is revision-guarded so concurrent lifecycle commands cannot
 * silently overwrite one another.
 */
@Service
public class PluginInstallationService {
    private final DSLContext dsl;

    public PluginInstallationService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public Installation registerStaged(String pluginId, String pluginVersion,
                                       String artifactSha256, String artifactKey) {
        validateIdentity(pluginId, pluginVersion, artifactSha256, artifactKey);
        int inserted = dsl.insertInto(INSTALLATION)
            .columns(INSTALLATION_PLUGIN_ID, INSTALLATION_PLUGIN_VERSION,
                INSTALLATION_ARTIFACT_SHA256, INSTALLATION_ARTIFACT_KEY, INSTALLATION_STATUS)
            .values(pluginId, pluginVersion, artifactSha256, artifactKey,
                PluginInstallationStatus.STAGED.code())
            .onConflict(INSTALLATION_PLUGIN_ID)
            .doNothing()
            .execute();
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
        PluginInstallationStatus from = PluginInstallationStatus.require(current.status());
        if (!PluginInstallationStatus.isKnown(targetStatus)
            || !from.canTransitionTo(PluginInstallationStatus.valueOf(targetStatus)))
            throw new PluginInstallationConflictException(
                "Illegal plugin installation transition: " + current.status() + " -> " + targetStatus);
        PluginInstallationStatus target = PluginInstallationStatus.valueOf(targetStatus);

        UpdateSetMoreStep<?> update = dsl.update(INSTALLATION)
            .set(INSTALLATION_STATUS, target.code())
            .set(INSTALLATION_FAILURE_CODE, (String) null)
            .set(INSTALLATION_REVISION, INSTALLATION_REVISION.plus(1))
            .set(INSTALLATION_UPDATED_AT, currentOffsetDateTime());
        if (target == PluginInstallationStatus.ACTIVE) {
            update = update.set(INSTALLATION_INSTALLED_AT, currentOffsetDateTime());
        }
        int updated = update
            .where(INSTALLATION_PLUGIN_ID.eq(pluginId)
                .and(INSTALLATION_REVISION.eq(expectedRevision))
                .and(INSTALLATION_STATUS.eq(current.status())))
            .execute();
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
        PluginInstallationStatus from = PluginInstallationStatus.require(current.status());
        if (!from.canTransitionTo(PluginInstallationStatus.FAILED))
            throw new PluginInstallationConflictException(
                "Plugin installation cannot fail from state: " + current.status());
        int updated = dsl.update(INSTALLATION)
            .set(INSTALLATION_STATUS, PluginInstallationStatus.FAILED.code())
            .set(INSTALLATION_FAILURE_CODE, failureCode)
            .set(INSTALLATION_REVISION, INSTALLATION_REVISION.plus(1))
            .set(INSTALLATION_UPDATED_AT, currentOffsetDateTime())
            .where(INSTALLATION_PLUGIN_ID.eq(pluginId)
                .and(INSTALLATION_REVISION.eq(expectedRevision))
                .and(INSTALLATION_STATUS.eq(current.status())))
            .execute();
        if (updated != 1)
            throw new PluginInstallationConflictException("Plugin installation changed concurrently");
        return findRequired(pluginId);
    }

    @Transactional(readOnly = true)
    public Installation findRequired(String pluginId) {
        var row = dsl.select(
                INSTALLATION_PLUGIN_ID, INSTALLATION_PLUGIN_VERSION, INSTALLATION_ARTIFACT_SHA256,
                INSTALLATION_ARTIFACT_KEY, INSTALLATION_STATUS, INSTALLATION_FAILURE_CODE,
                INSTALLATION_REVISION, INSTALLATION_INSTALLED_AT, INSTALLATION_UPDATED_AT)
            .from(INSTALLATION)
            .where(INSTALLATION_PLUGIN_ID.eq(pluginId))
            .fetchOne();
        if (row == null) throw new PluginInstallationNotFoundException(pluginId);
        return map(row);
    }

    @Transactional(readOnly = true)
    public java.util.List<Installation> findByStatus(String status) {
        if (!PluginInstallationStatus.isKnown(status))
            throw new IllegalArgumentException("Unknown plugin installation status");
        return dsl.select(
                INSTALLATION_PLUGIN_ID, INSTALLATION_PLUGIN_VERSION, INSTALLATION_ARTIFACT_SHA256,
                INSTALLATION_ARTIFACT_KEY, INSTALLATION_STATUS, INSTALLATION_FAILURE_CODE,
                INSTALLATION_REVISION, INSTALLATION_INSTALLED_AT, INSTALLATION_UPDATED_AT)
            .from(INSTALLATION)
            .where(INSTALLATION_STATUS.eq(status))
            .orderBy(INSTALLATION_PLUGIN_ID)
            .fetch(this::map);
    }

    private Installation findRequiredForUpdate(String pluginId) {
        var row = dsl.select(
                INSTALLATION_PLUGIN_ID, INSTALLATION_PLUGIN_VERSION, INSTALLATION_ARTIFACT_SHA256,
                INSTALLATION_ARTIFACT_KEY, INSTALLATION_STATUS, INSTALLATION_FAILURE_CODE,
                INSTALLATION_REVISION, INSTALLATION_INSTALLED_AT, INSTALLATION_UPDATED_AT)
            .from(INSTALLATION)
            .where(INSTALLATION_PLUGIN_ID.eq(pluginId))
            .forUpdate()
            .fetchOne();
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
            row.get(INSTALLATION_PLUGIN_ID),
            row.get(INSTALLATION_PLUGIN_VERSION),
            row.get(INSTALLATION_ARTIFACT_SHA256),
            row.get(INSTALLATION_ARTIFACT_KEY),
            row.get(INSTALLATION_STATUS),
            row.get(INSTALLATION_FAILURE_CODE),
            row.get(INSTALLATION_REVISION),
            row.get(INSTALLATION_INSTALLED_AT),
            row.get(INSTALLATION_UPDATED_AT)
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
