package io.framework.core.plugin;

import static org.jooq.impl.DSL.currentOffsetDateTime;

import io.framework.core.jooq.Tables;
import org.jooq.DSLContext;
import org.jooq.UpdateSetMoreStep;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Durable plugin installation state machine.
 *
 * <p>Runtime objects and Gate registrations are deliberately not stored here. Every transition is
 * revision-guarded so concurrent lifecycle commands cannot silently overwrite one another.
 */
@Service
public class PluginInstallationService {
    private final DSLContext dsl;

    public PluginInstallationService(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public Installation registerStaged(
            String pluginId, String pluginVersion, String artifactSha256, String artifactKey) {
        validateIdentity(pluginId, pluginVersion, artifactSha256, artifactKey);
        int inserted =
                dsl.insertInto(Tables.FW_PLUGIN_INSTALLATION)
                        .columns(
                                Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID,
                                Tables.FW_PLUGIN_INSTALLATION.PLUGIN_VERSION,
                                Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_SHA256,
                                Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_KEY,
                                Tables.FW_PLUGIN_INSTALLATION.STATUS)
                        .values(
                                pluginId,
                                pluginVersion,
                                artifactSha256,
                                artifactKey,
                                PluginInstallationStatus.STAGED.code())
                        .onConflict(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID)
                        .doNothing()
                        .execute();
        if (inserted == 1) {
            return findRequired(pluginId);
        }
        Installation current = findRequiredForUpdate(pluginId);
        if (!PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
            throw new PluginInstallationConflictException(
                    "Plugin already has an installation record: " + pluginId);
        }
        return restageFromUninstalling(current, pluginVersion, artifactSha256, artifactKey);
    }

    /**
     * Reuses the terminal uninstall audit row for a new first-party install of the same pluginId.
     * Stable contributed Node identities are reused by provisioning; the previous artifact remains
     * immutable in the artifact store.
     */
    @Transactional
    public Installation restageFromUninstalling(
            String pluginId, String pluginVersion, String artifactSha256, String artifactKey) {
        validateIdentity(pluginId, pluginVersion, artifactSha256, artifactKey);
        Installation current = findRequiredForUpdate(pluginId);
        if (!PluginInstallationStatus.UNINSTALLING.matches(current.status())) {
            throw new PluginInstallationConflictException(
                    "Only UNINSTALLING installations can be restaged: " + current.status());
        }
        return restageFromUninstalling(current, pluginVersion, artifactSha256, artifactKey);
    }

    private Installation restageFromUninstalling(
            Installation current, String pluginVersion, String artifactSha256, String artifactKey) {
        int updated =
                dsl.update(Tables.FW_PLUGIN_INSTALLATION)
                        .set(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_VERSION, pluginVersion)
                        .set(Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_SHA256, artifactSha256)
                        .set(Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_KEY, artifactKey)
                        .set(
                                Tables.FW_PLUGIN_INSTALLATION.STATUS,
                                PluginInstallationStatus.STAGED.code())
                        .set(Tables.FW_PLUGIN_INSTALLATION.FAILURE_CODE, (String) null)
                        .set(
                                Tables.FW_PLUGIN_INSTALLATION.INSTALLED_AT,
                                (java.time.OffsetDateTime) null)
                        .set(
                                Tables.FW_PLUGIN_INSTALLATION.REVISION,
                                Tables.FW_PLUGIN_INSTALLATION.REVISION.plus(1))
                        .set(Tables.FW_PLUGIN_INSTALLATION.UPDATED_AT, currentOffsetDateTime())
                        .where(
                                Tables.FW_PLUGIN_INSTALLATION
                                        .PLUGIN_ID
                                        .eq(current.pluginId())
                                        .and(
                                                Tables.FW_PLUGIN_INSTALLATION.REVISION.eq(
                                                        current.revision()))
                                        .and(
                                                Tables.FW_PLUGIN_INSTALLATION.STATUS.eq(
                                                        PluginInstallationStatus.UNINSTALLING
                                                                .code())))
                        .execute();
        if (updated != 1) {
            throw new PluginInstallationConflictException(
                    "Plugin installation changed concurrently during restage");
        }
        return findRequired(current.pluginId());
    }

    @Transactional
    public Installation transition(String pluginId, String targetStatus, long expectedRevision) {
        if (pluginId == null || pluginId.isBlank())
            throw new IllegalArgumentException("pluginId is required");
        if (targetStatus == null || targetStatus.isBlank())
            throw new IllegalArgumentException("targetStatus is required");
        Installation current = findRequiredForUpdate(pluginId);
        if (current.revision() != expectedRevision)
            throw new PluginInstallationConflictException("Plugin installation revision conflict");
        PluginInstallationStatus from = PluginInstallationStatus.require(current.status());
        PluginInstallationStatus target;
        try {
            target = PluginInstallationStatus.require(targetStatus);
        } catch (IllegalArgumentException exception) {
            throw new PluginInstallationConflictException(
                    "Illegal plugin installation transition: "
                            + current.status()
                            + " -> "
                            + targetStatus);
        }
        if (!from.canTransitionTo(target))
            throw new PluginInstallationConflictException(
                    "Illegal plugin installation transition: "
                            + current.status()
                            + " -> "
                            + targetStatus);

        UpdateSetMoreStep<?> update =
                dsl.update(Tables.FW_PLUGIN_INSTALLATION)
                        .set(Tables.FW_PLUGIN_INSTALLATION.STATUS, target.code())
                        .set(Tables.FW_PLUGIN_INSTALLATION.FAILURE_CODE, (String) null)
                        .set(
                                Tables.FW_PLUGIN_INSTALLATION.REVISION,
                                Tables.FW_PLUGIN_INSTALLATION.REVISION.plus(1))
                        .set(Tables.FW_PLUGIN_INSTALLATION.UPDATED_AT, currentOffsetDateTime());
        if (target == PluginInstallationStatus.ACTIVE) {
            update =
                    update.set(Tables.FW_PLUGIN_INSTALLATION.INSTALLED_AT, currentOffsetDateTime());
        }
        int updated =
                update.where(
                                Tables.FW_PLUGIN_INSTALLATION
                                        .PLUGIN_ID
                                        .eq(pluginId)
                                        .and(
                                                Tables.FW_PLUGIN_INSTALLATION.REVISION.eq(
                                                        expectedRevision))
                                        .and(
                                                Tables.FW_PLUGIN_INSTALLATION.STATUS.eq(
                                                        current.status())))
                        .execute();
        if (updated != 1)
            throw new PluginInstallationConflictException(
                    "Plugin installation changed concurrently");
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
        int updated =
                dsl.update(Tables.FW_PLUGIN_INSTALLATION)
                        .set(
                                Tables.FW_PLUGIN_INSTALLATION.STATUS,
                                PluginInstallationStatus.FAILED.code())
                        .set(Tables.FW_PLUGIN_INSTALLATION.FAILURE_CODE, failureCode)
                        .set(
                                Tables.FW_PLUGIN_INSTALLATION.REVISION,
                                Tables.FW_PLUGIN_INSTALLATION.REVISION.plus(1))
                        .set(Tables.FW_PLUGIN_INSTALLATION.UPDATED_AT, currentOffsetDateTime())
                        .where(
                                Tables.FW_PLUGIN_INSTALLATION
                                        .PLUGIN_ID
                                        .eq(pluginId)
                                        .and(
                                                Tables.FW_PLUGIN_INSTALLATION.REVISION.eq(
                                                        expectedRevision))
                                        .and(
                                                Tables.FW_PLUGIN_INSTALLATION.STATUS.eq(
                                                        current.status())))
                        .execute();
        if (updated != 1)
            throw new PluginInstallationConflictException(
                    "Plugin installation changed concurrently");
        return findRequired(pluginId);
    }

    @Transactional(readOnly = true)
    public Installation findRequired(String pluginId) {
        var row =
                dsl.select(
                                Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID,
                                Tables.FW_PLUGIN_INSTALLATION.PLUGIN_VERSION,
                                Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_SHA256,
                                Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_KEY,
                                Tables.FW_PLUGIN_INSTALLATION.STATUS,
                                Tables.FW_PLUGIN_INSTALLATION.FAILURE_CODE,
                                Tables.FW_PLUGIN_INSTALLATION.REVISION,
                                Tables.FW_PLUGIN_INSTALLATION.INSTALLED_AT,
                                Tables.FW_PLUGIN_INSTALLATION.UPDATED_AT)
                        .from(Tables.FW_PLUGIN_INSTALLATION)
                        .where(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID.eq(pluginId))
                        .fetchOne();
        if (row == null) throw new PluginInstallationNotFoundException(pluginId);
        return map(row);
    }

    @Transactional(readOnly = true)
    public java.util.List<Installation> findPage(String afterPluginId, int limit) {
        if (limit < 1 || limit > 100)
            throw new IllegalArgumentException("limit must be between 1 and 100");
        if (afterPluginId != null
                && !afterPluginId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+$"))
            throw new IllegalArgumentException("Invalid afterPluginId");

        var afterCondition =
                afterPluginId == null
                        ? org.jooq.impl.DSL.noCondition()
                        : Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID.gt(afterPluginId);
        return dsl.select(
                        Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID,
                        Tables.FW_PLUGIN_INSTALLATION.PLUGIN_VERSION,
                        Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_SHA256,
                        Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_KEY,
                        Tables.FW_PLUGIN_INSTALLATION.STATUS,
                        Tables.FW_PLUGIN_INSTALLATION.FAILURE_CODE,
                        Tables.FW_PLUGIN_INSTALLATION.REVISION,
                        Tables.FW_PLUGIN_INSTALLATION.INSTALLED_AT,
                        Tables.FW_PLUGIN_INSTALLATION.UPDATED_AT)
                .from(Tables.FW_PLUGIN_INSTALLATION)
                .where(afterCondition)
                .orderBy(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID)
                .limit(limit + 1)
                .fetch(this::map);
    }

    @Transactional(readOnly = true)
    public java.util.List<Installation> findByStatus(String status) {
        if (!PluginInstallationStatus.isKnown(status))
            throw new IllegalArgumentException("Unknown plugin installation status");
        return dsl.select(
                        Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID,
                        Tables.FW_PLUGIN_INSTALLATION.PLUGIN_VERSION,
                        Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_SHA256,
                        Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_KEY,
                        Tables.FW_PLUGIN_INSTALLATION.STATUS,
                        Tables.FW_PLUGIN_INSTALLATION.FAILURE_CODE,
                        Tables.FW_PLUGIN_INSTALLATION.REVISION,
                        Tables.FW_PLUGIN_INSTALLATION.INSTALLED_AT,
                        Tables.FW_PLUGIN_INSTALLATION.UPDATED_AT)
                .from(Tables.FW_PLUGIN_INSTALLATION)
                .where(Tables.FW_PLUGIN_INSTALLATION.STATUS.eq(status))
                .orderBy(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID)
                .fetch(this::map);
    }

    private Installation findRequiredForUpdate(String pluginId) {
        var row =
                dsl.select(
                                Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID,
                                Tables.FW_PLUGIN_INSTALLATION.PLUGIN_VERSION,
                                Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_SHA256,
                                Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_KEY,
                                Tables.FW_PLUGIN_INSTALLATION.STATUS,
                                Tables.FW_PLUGIN_INSTALLATION.FAILURE_CODE,
                                Tables.FW_PLUGIN_INSTALLATION.REVISION,
                                Tables.FW_PLUGIN_INSTALLATION.INSTALLED_AT,
                                Tables.FW_PLUGIN_INSTALLATION.UPDATED_AT)
                        .from(Tables.FW_PLUGIN_INSTALLATION)
                        .where(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID.eq(pluginId))
                        .forUpdate()
                        .fetchOne();
        if (row == null) throw new PluginInstallationNotFoundException(pluginId);
        return map(row);
    }

    private void validateIdentity(
            String pluginId, String pluginVersion, String artifactSha256, String artifactKey) {
        if (pluginId == null || !pluginId.matches("^[a-z][a-z0-9]*(\\.[a-z][a-z0-9-]*)+$"))
            throw new IllegalArgumentException("Invalid pluginId");
        SemanticVersion.parse(pluginVersion);
        if (artifactSha256 == null || !artifactSha256.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException("Invalid artifact SHA-256");
        if (artifactKey == null || !artifactKey.equals(artifactSha256 + ".jar"))
            throw new IllegalArgumentException(
                    "artifactKey must match the installation SHA-256 content address");
    }

    private Installation map(org.jooq.Record row) {
        return new Installation(
                row.get(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID),
                row.get(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_VERSION),
                row.get(Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_SHA256),
                row.get(Tables.FW_PLUGIN_INSTALLATION.ARTIFACT_KEY),
                row.get(Tables.FW_PLUGIN_INSTALLATION.STATUS),
                row.get(Tables.FW_PLUGIN_INSTALLATION.FAILURE_CODE),
                row.get(Tables.FW_PLUGIN_INSTALLATION.REVISION),
                row.get(Tables.FW_PLUGIN_INSTALLATION.INSTALLED_AT),
                row.get(Tables.FW_PLUGIN_INSTALLATION.UPDATED_AT));
    }

    public record Installation(
            String pluginId,
            String pluginVersion,
            String artifactSha256,
            String artifactKey,
            String status,
            String failureCode,
            long revision,
            java.time.OffsetDateTime installedAt,
            java.time.OffsetDateTime updatedAt) {}

    public static class PluginInstallationConflictException extends RuntimeException {
        public PluginInstallationConflictException(String message) {
            super(message);
        }
    }

    public static class PluginInstallationNotFoundException extends RuntimeException {
        public PluginInstallationNotFoundException(String pluginId) {
            super("Plugin installation not found: " + pluginId);
        }
    }
}
