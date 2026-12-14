package io.framework.core.auth.authorization;

import io.framework.api.app.AppManifestSnapshot;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.node.PlatformBootstrap;
import org.springframework.http.HttpStatus;
import org.jooq.DSLContext;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import io.framework.core.auth.audit.AuthorizationDecisionAuditRepository;
/**
 * Evaluates exact Framework action grants for each authenticated principal.
 * Business-resource ownership and tenant/store policies remain with the target Node.
 */
@Service
public class FrameworkActionAuthorization {
    private final DSLContext dsl;
    private final Clock clock;
    private final AuthorizationDecisionAuditRepository audit;
    private final AppManifestAuthorization manifests;

    public FrameworkActionAuthorization(DSLContext dsl, Clock clock,
                                        AuthorizationDecisionAuditRepository audit,
                                        AppManifestAuthorization manifests) {
        this.dsl = dsl;
        this.clock = clock;
        this.audit = audit;
        this.manifests = manifests;
    }

    public void authorize(UUID targetNodeId, String action, AuthenticatedContext context,
                          boolean serviceRequired, boolean humanRequired) {
        authorize(targetNodeId, action, context, serviceRequired, humanRequired, null);
    }

    public void authorize(UUID targetNodeId, String action, AuthenticatedContext context,
                          boolean serviceRequired, boolean humanRequired, UUID correlationId) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (context == null) {
            deny(targetNodeId, action, null, "AUTHENTICATED_CONTEXT_MISSING", now, correlationId);
        }
        if (!serviceRequired && !humanRequired) {
            deny(targetNodeId, action, context, "NO_REQUIRED_PRINCIPAL", now, correlationId);
        }
        if (humanRequired && !hasHumanGrant(context.humanNodeId(), targetNodeId, action, now)) {
            deny(targetNodeId, action, context, "HUMAN_ACTION_GRANT_MISSING", now, correlationId);
        }
        String manifestVersion = null;
        String manifestHash = null;
        if (serviceRequired) {
            UUID appNodeId = appNodeId(context);
            if (appNodeId == null)
                deny(targetNodeId, action, context, "APP_IDENTITY_MISSING", now, correlationId);
            try {
                AppManifestSnapshot manifest = manifests.requireCurrentDeclaration(appNodeId, action);
                manifestVersion = manifest.version();
                manifestHash = manifest.sha256();
            } catch (ResponseStatusException exception) {
                audit.append(targetNodeId, action, context, "DENY",
                    manifestReasonCode(exception), now, correlationId);
                throw exception;
            }
            if (!hasAppGrant(context, appNodeId, targetNodeId, action, manifestVersion, manifestHash, now))
                deny(targetNodeId, action, context, "APP_ACTION_GRANT_MISSING", now, correlationId);
        }
        audit.append(targetNodeId, action, context, "ALLOW", "ACTION_GRANTS_MATCHED", now, correlationId);
    }

    private void deny(UUID targetNodeId, String action, AuthenticatedContext context,
                      String reasonCode, OffsetDateTime evaluatedAt, UUID correlationId) {
        audit.append(targetNodeId, action, context, "DENY", reasonCode, evaluatedAt, correlationId);
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
            "Framework authorization denied: " + reasonCode);
    }

    private boolean hasHumanGrant(UUID humanNodeId, UUID targetNodeId, String action, OffsetDateTime now) {
        if (humanNodeId == null) return false;
        org.jooq.Record row = dsl.fetchOne("""
            SELECT EXISTS (
                SELECT 1
                FROM fw_node human
                JOIN fw_node_relation membership
                  ON membership.source_node_id=human.id
                 AND membership.source_node_type_id=?
                 AND membership.relation_type='AUTH.MEMBER_OF'
                 AND membership.declared_by_node_id=?
                 AND membership.status='ACTIVE'
                 AND membership.valid_from<=?::timestamptz
                 AND (membership.valid_until IS NULL OR membership.valid_until>?::timestamptz)
                JOIN fw_node role
                  ON role.id=membership.target_node_id
                 AND role.type_id=?
                 AND role.status='ACTIVE'
                JOIN fw_node_relation grant_relation
                  ON grant_relation.source_node_id=role.id
                 AND grant_relation.source_node_type_id=?
                 AND grant_relation.relation_type='AUTH.GRANTS_ACTION'
                 AND grant_relation.target_node_id=?
                 AND grant_relation.declared_by_node_id=?
                 AND grant_relation.status='ACTIVE'
                 AND grant_relation.attributes->>'actionId'=?
                 AND grant_relation.valid_from<=?::timestamptz
                 AND (grant_relation.valid_until IS NULL OR grant_relation.valid_until>?::timestamptz)
                JOIN fw_node target
                  ON target.id=grant_relation.target_node_id
                 AND target.status='ACTIVE'
                WHERE human.id=? AND human.type_id=? AND human.status='ACTIVE'
            ) AS allowed
            """,
            PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID, PlatformBootstrap.PLATFORM_NODE_ID, now, now,
            PlatformBootstrap.AUTH_ROLE_TYPE_ID,
            PlatformBootstrap.AUTH_ROLE_TYPE_ID, targetNodeId, PlatformBootstrap.PLATFORM_NODE_ID,
            action, now, now, humanNodeId, PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID);
        return Boolean.TRUE.equals(row.get("allowed", Boolean.class));
    }

    private UUID appNodeId(AuthenticatedContext context) {
        if (context == null || context.serviceNodeId() == null || context.clientId() == null
            || context.attributes() == null) return null;
        Object appValue = context.attributes().get("appNodeId");
        if (!(appValue instanceof String appText) || appText.isBlank()) return null;
        try { return UUID.fromString(appText); }
        catch (IllegalArgumentException exception) { return null; }
    }

    private String manifestReasonCode(ResponseStatusException exception) {
        return switch (exception.getStatusCode().value()) {
            case 401 -> "APP_IDENTITY_MISSING";
            case 403 -> "APP_MANIFEST_DECLARATION_MISSING";
            case 409 -> "APP_MANIFEST_VERSION_NOT_CURRENT";
            case 502 -> "APP_MANIFEST_BINDING_INVALID";
            case 503 -> "APP_MANIFEST_RESOLVER_UNAVAILABLE";
            default -> "APP_MANIFEST_CHECK_FAILED";
        };
    }

    private boolean hasAppGrant(AuthenticatedContext context, UUID appNodeId, UUID targetNodeId,
                                String action, String manifestVersion, String manifestHash, OffsetDateTime now) {
        if (context.serviceNodeId() == null || context.clientId() == null
            || appNodeId == null || manifestVersion == null || manifestHash == null) return false;
        org.jooq.Record row = dsl.fetchOne("""
            SELECT EXISTS (
                SELECT 1
                FROM fw_node app
                JOIN fw_node_relation grant_relation
                  ON grant_relation.source_node_id=app.id
                 AND grant_relation.source_node_type_id=?
                 AND grant_relation.relation_type='APP.GRANTS_ACTION'
                 AND grant_relation.target_node_id=?
                 AND grant_relation.declared_by_node_id=?
                 AND grant_relation.status='ACTIVE'
                 AND grant_relation.attributes->>'actionId'=?
                 AND grant_relation.valid_from<=?::timestamptz
                 AND (grant_relation.valid_until IS NULL OR grant_relation.valid_until>?::timestamptz)
                JOIN fw_node_relation request_relation
                  ON request_relation.id::text=grant_relation.attributes->>'requestRelationId'
                 AND request_relation.source_node_id=app.id
                 AND request_relation.source_node_type_id=?
                 AND request_relation.relation_type='APP.REQUESTS_ACTION'
                 AND request_relation.target_node_id=grant_relation.target_node_id
                 AND request_relation.declared_by_node_id=app.id
                 AND request_relation.status='ACTIVE'
                 AND request_relation.attributes->>'actionId'=grant_relation.attributes->>'actionId'
                 AND request_relation.attributes->>'manifestVersion'=?
                 AND request_relation.attributes->>'manifestHash'=?
                 AND request_relation.valid_from<=?::timestamptz
                 AND (request_relation.valid_until IS NULL OR request_relation.valid_until>?::timestamptz)
                JOIN fw_node target
                  ON target.id=grant_relation.target_node_id
                 AND target.status='ACTIVE'
                WHERE app.id=? AND app.type_id=? AND app.status='ACTIVE'
                  AND NOT EXISTS (
                    SELECT 1
                    FROM fw_node_relation suspension
                    WHERE suspension.source_node_id=app.id
                      AND suspension.source_node_type_id=?
                      AND suspension.relation_type='APP.SUSPENDED'
                      AND suspension.target_node_id=?
                      AND suspension.declared_by_node_id=?
                      AND suspension.status='ACTIVE'
                      AND suspension.valid_from<=?::timestamptz
                      AND (suspension.valid_until IS NULL OR suspension.valid_until>?::timestamptz)
                  )
            ) AS allowed
            """,
            PlatformBootstrap.APP_TYPE_ID, targetNodeId, PlatformBootstrap.PLATFORM_NODE_ID,
            action, now, now, PlatformBootstrap.APP_TYPE_ID, manifestVersion, manifestHash, now, now,
            appNodeId, PlatformBootstrap.APP_TYPE_ID,
            PlatformBootstrap.APP_TYPE_ID, PlatformBootstrap.PLATFORM_NODE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, now, now);
        return Boolean.TRUE.equals(row.get("allowed", Boolean.class));
    }

}
