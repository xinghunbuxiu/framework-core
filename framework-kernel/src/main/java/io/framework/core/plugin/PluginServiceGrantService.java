package io.framework.core.plugin;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.jooq.Tables;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 平台持有的持久授权。Manifest 声明在运行时另行校验，永不自动创建或修改授权。 */
@Service
public class PluginServiceGrantService {
    private final DSLContext dsl;
    private final PluginServiceRegistry registry;
    private final PluginServiceCatalog hostServices;
    private final PlatformAdministratorGuard administrators;

    public PluginServiceGrantService(
            DSLContext dsl,
            PluginServiceRegistry registry,
            PlatformAdministratorGuard administrators,
            PluginServiceCatalog hostServices) {
        this.dsl = dsl;
        this.registry = registry;
        this.administrators = administrators;
        this.hostServices = hostServices;
    }

    @Transactional
    public Grant grant(
            String pluginId,
            String serviceId,
            String contractVersion,
            AuthenticatedContext actorContext) {
        administrators.requireHumanAdministrator(actorContext);
        validate(pluginId, serviceId, contractVersion);
        if (!dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_PLUGIN_INSTALLATION)
                        .where(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID.eq(pluginId))))
            throw new IllegalArgumentException("Plugin installation does not exist: " + pluginId);
        if (!registry.isRegistered(serviceId, contractVersion))
            throw new IllegalArgumentException(
                    "Framework service/version is not registered: " + serviceId);
        int inserted =
                dsl.insertInto(Tables.FW_PLUGIN_SERVICE_GRANT)
                        .columns(
                                Tables.FW_PLUGIN_SERVICE_GRANT.PLUGIN_ID,
                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID,
                                Tables.FW_PLUGIN_SERVICE_GRANT.CONTRACT_VERSION,
                                Tables.FW_PLUGIN_SERVICE_GRANT.STATUS,
                                Tables.FW_PLUGIN_SERVICE_GRANT.GRANTED_AT)
                        .values(
                                val(pluginId),
                                val(serviceId),
                                val(contractVersion),
                                val(PluginServiceGrantStatus.GRANTED.code()),
                                currentOffsetDateTime())
                        .onConflict(
                                Tables.FW_PLUGIN_SERVICE_GRANT.PLUGIN_ID,
                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID)
                        .doNothing()
                        .execute();
        if (inserted != 1)
            throw new PluginServiceGrantConflictException(
                    "A grant record already exists for this plugin/service");
        return findRequiredInternal(pluginId, serviceId);
    }

    @Transactional
    public Grant regrant(
            String pluginId,
            String serviceId,
            String contractVersion,
            long expectedRevision,
            AuthenticatedContext actorContext) {
        administrators.requireHumanAdministrator(actorContext);
        validate(pluginId, serviceId, contractVersion);
        if (!dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_PLUGIN_INSTALLATION)
                        .where(Tables.FW_PLUGIN_INSTALLATION.PLUGIN_ID.eq(pluginId))))
            throw new IllegalArgumentException("Plugin installation does not exist: " + pluginId);
        if (!registry.isRegistered(serviceId, contractVersion))
            throw new IllegalArgumentException(
                    "Framework service/version is not registered: " + serviceId);
        Grant current = findRequiredForUpdate(pluginId, serviceId);
        if (current.revision() != expectedRevision)
            throw new PluginServiceGrantConflictException("Plugin service grant revision conflict");
        if (!PluginServiceGrantStatus.REVOKED.matches(current.status()))
            throw new PluginServiceGrantConflictException(
                    "Only a revoked grant can be reactivated");
        int updated =
                dsl.update(Tables.FW_PLUGIN_SERVICE_GRANT)
                        .set(Tables.FW_PLUGIN_SERVICE_GRANT.CONTRACT_VERSION, contractVersion)
                        .set(
                                Tables.FW_PLUGIN_SERVICE_GRANT.STATUS,
                                PluginServiceGrantStatus.GRANTED.code())
                        .set(Tables.FW_PLUGIN_SERVICE_GRANT.GRANTED_AT, currentOffsetDateTime())
                        .setNull(Tables.FW_PLUGIN_SERVICE_GRANT.REVOKED_AT)
                        .set(
                                Tables.FW_PLUGIN_SERVICE_GRANT.REVISION,
                                Tables.FW_PLUGIN_SERVICE_GRANT.REVISION.plus(1))
                        .set(Tables.FW_PLUGIN_SERVICE_GRANT.UPDATED_AT, currentOffsetDateTime())
                        .where(
                                Tables.FW_PLUGIN_SERVICE_GRANT
                                        .PLUGIN_ID
                                        .eq(pluginId)
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID.eq(
                                                        serviceId))
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.REVISION.eq(
                                                        expectedRevision))
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.STATUS.eq(
                                                        PluginServiceGrantStatus.REVOKED.code())))
                        .execute();
        if (updated != 1)
            throw new PluginServiceGrantConflictException(
                    "Plugin service grant changed concurrently");
        return findRequiredInternal(pluginId, serviceId);
    }

    @Transactional
    public Grant revoke(
            String pluginId,
            String serviceId,
            long expectedRevision,
            AuthenticatedContext actorContext) {
        administrators.requireHumanAdministrator(actorContext);
        Grant current = findRequiredForUpdate(pluginId, serviceId);
        if (current.revision() != expectedRevision)
            throw new PluginServiceGrantConflictException("Plugin service grant revision conflict");
        if (!PluginServiceGrantStatus.GRANTED.matches(current.status()))
            throw new PluginServiceGrantConflictException("Only an active grant can be revoked");
        int updated =
                dsl.update(Tables.FW_PLUGIN_SERVICE_GRANT)
                        .set(
                                Tables.FW_PLUGIN_SERVICE_GRANT.STATUS,
                                PluginServiceGrantStatus.REVOKED.code())
                        .set(Tables.FW_PLUGIN_SERVICE_GRANT.REVOKED_AT, currentOffsetDateTime())
                        .set(
                                Tables.FW_PLUGIN_SERVICE_GRANT.REVISION,
                                Tables.FW_PLUGIN_SERVICE_GRANT.REVISION.plus(1))
                        .set(Tables.FW_PLUGIN_SERVICE_GRANT.UPDATED_AT, currentOffsetDateTime())
                        .where(
                                Tables.FW_PLUGIN_SERVICE_GRANT
                                        .PLUGIN_ID
                                        .eq(pluginId)
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID.eq(
                                                        serviceId))
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.REVISION.eq(
                                                        expectedRevision))
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.STATUS.eq(
                                                        PluginServiceGrantStatus.GRANTED.code())))
                        .execute();
        if (updated != 1)
            throw new PluginServiceGrantConflictException(
                    "Plugin service grant changed concurrently");
        return findRequiredInternal(pluginId, serviceId);
    }

    @Transactional(readOnly = true)
    public boolean isGranted(String pluginId, String serviceId, String contractVersion) {
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_PLUGIN_SERVICE_GRANT)
                        .where(
                                Tables.FW_PLUGIN_SERVICE_GRANT
                                        .PLUGIN_ID
                                        .eq(pluginId)
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID.eq(
                                                        serviceId))
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.CONTRACT_VERSION.eq(
                                                        contractVersion))
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.STATUS.eq(
                                                        PluginServiceGrantStatus.GRANTED.code()))));
    }

    @Transactional(readOnly = true)
    public Grant findRequired(
            String pluginId, String serviceId, AuthenticatedContext actorContext) {
        administrators.requireHumanAdministrator(actorContext);
        return findRequiredInternal(pluginId, serviceId);
    }

    private Grant findRequiredInternal(String pluginId, String serviceId) {
        var row =
                dsl.select(
                                Tables.FW_PLUGIN_SERVICE_GRANT.PLUGIN_ID,
                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID,
                                Tables.FW_PLUGIN_SERVICE_GRANT.CONTRACT_VERSION,
                                Tables.FW_PLUGIN_SERVICE_GRANT.STATUS,
                                Tables.FW_PLUGIN_SERVICE_GRANT.REVISION,
                                Tables.FW_PLUGIN_SERVICE_GRANT.GRANTED_AT,
                                Tables.FW_PLUGIN_SERVICE_GRANT.REVOKED_AT,
                                Tables.FW_PLUGIN_SERVICE_GRANT.UPDATED_AT)
                        .from(Tables.FW_PLUGIN_SERVICE_GRANT)
                        .where(
                                Tables.FW_PLUGIN_SERVICE_GRANT
                                        .PLUGIN_ID
                                        .eq(pluginId)
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID.eq(
                                                        serviceId)))
                        .fetchOne();
        if (row == null) throw new PluginServiceGrantNotFoundException(pluginId, serviceId);
        return map(row);
    }

    private Grant findRequiredForUpdate(String pluginId, String serviceId) {
        var row =
                dsl.select(
                                Tables.FW_PLUGIN_SERVICE_GRANT.PLUGIN_ID,
                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID,
                                Tables.FW_PLUGIN_SERVICE_GRANT.CONTRACT_VERSION,
                                Tables.FW_PLUGIN_SERVICE_GRANT.STATUS,
                                Tables.FW_PLUGIN_SERVICE_GRANT.REVISION,
                                Tables.FW_PLUGIN_SERVICE_GRANT.GRANTED_AT,
                                Tables.FW_PLUGIN_SERVICE_GRANT.REVOKED_AT,
                                Tables.FW_PLUGIN_SERVICE_GRANT.UPDATED_AT)
                        .from(Tables.FW_PLUGIN_SERVICE_GRANT)
                        .where(
                                Tables.FW_PLUGIN_SERVICE_GRANT
                                        .PLUGIN_ID
                                        .eq(pluginId)
                                        .and(
                                                Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID.eq(
                                                        serviceId)))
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
        hostServices.requireGrantAllowed(pluginId, serviceId);
    }

    private Grant map(org.jooq.Record row) {
        return new Grant(
                row.get(Tables.FW_PLUGIN_SERVICE_GRANT.PLUGIN_ID),
                row.get(Tables.FW_PLUGIN_SERVICE_GRANT.SERVICE_ID),
                row.get(Tables.FW_PLUGIN_SERVICE_GRANT.CONTRACT_VERSION),
                row.get(Tables.FW_PLUGIN_SERVICE_GRANT.STATUS),
                row.get(Tables.FW_PLUGIN_SERVICE_GRANT.REVISION),
                row.get(Tables.FW_PLUGIN_SERVICE_GRANT.GRANTED_AT),
                row.get(Tables.FW_PLUGIN_SERVICE_GRANT.REVOKED_AT),
                row.get(Tables.FW_PLUGIN_SERVICE_GRANT.UPDATED_AT));
    }

    public record Grant(
            String pluginId,
            String serviceId,
            String contractVersion,
            String status,
            long revision,
            OffsetDateTime grantedAt,
            OffsetDateTime revokedAt,
            OffsetDateTime updatedAt) {}

    public static class PluginServiceGrantConflictException extends RuntimeException {
        public PluginServiceGrantConflictException(String message) {
            super(message);
        }
    }

    public static class PluginServiceGrantNotFoundException extends RuntimeException {
        public PluginServiceGrantNotFoundException(String pluginId, String serviceId) {
            super("Plugin service grant not found: " + pluginId + "/" + serviceId);
        }
    }
}
