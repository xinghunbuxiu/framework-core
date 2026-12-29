package io.framework.core.authorization;

import static io.framework.core.authorization.AuthorizationCodes.APP_GRANTS_ACTION;
import static io.framework.core.authorization.AuthorizationCodes.APP_REQUESTS_ACTION;
import static io.framework.core.authorization.AuthorizationCodes.APP_SUSPENDED;
import static io.framework.core.authorization.AuthorizationCodes.ATTR_ACTION_ID;
import static io.framework.core.authorization.AuthorizationCodes.ATTR_MANIFEST_HASH;
import static io.framework.core.authorization.AuthorizationCodes.ATTR_MANIFEST_VERSION;
import static io.framework.core.authorization.AuthorizationCodes.ATTR_REQUEST_RELATION_ID;
import static io.framework.core.authorization.AuthorizationCodes.AUTH_GRANTS_ACTION;
import static io.framework.core.authorization.AuthorizationCodes.AUTH_MEMBER_OF;
import static io.framework.core.database.JooqExpressions.attrText;
import static io.framework.core.database.JooqExpressions.uuidText;
import static io.framework.core.jooq.Tables.FW_NODE;
import static io.framework.core.jooq.Tables.FW_NODE_RELATION;
import static org.jooq.impl.DSL.selectOne;

import io.framework.api.app.AppManifestSnapshot;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.audit.AuthorizationDecision;
import io.framework.core.authorization.audit.AuthorizationDecisionAuditRepository;
import io.framework.core.node.PlatformBootstrap;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Evaluates exact Framework action grants for each authenticated principal. Business-resource
 * ownership and tenant/store policies remain with the target Node.
 */
@Service
public class FrameworkActionAuthorization {
    private final DSLContext dsl;
    private final Clock clock;
    private final AuthorizationDecisionAuditRepository audit;
    private final AppManifestAuthorization manifests;

    public FrameworkActionAuthorization(
            DSLContext dsl,
            Clock clock,
            AuthorizationDecisionAuditRepository audit,
            AppManifestAuthorization manifests) {
        this.dsl = dsl;
        this.clock = clock;
        this.audit = audit;
        this.manifests = manifests;
    }

    public void authorize(
            UUID targetNodeId,
            String action,
            AuthenticatedContext context,
            boolean serviceRequired,
            boolean humanRequired) {
        authorize(targetNodeId, action, context, serviceRequired, humanRequired, null);
    }

    public void authorize(
            UUID targetNodeId,
            String action,
            AuthenticatedContext context,
            boolean serviceRequired,
            boolean humanRequired,
            UUID correlationId) {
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
                AppManifestSnapshot manifest =
                        manifests.requireCurrentDeclaration(appNodeId, action);
                manifestVersion = manifest.version();
                manifestHash = manifest.sha256();
            } catch (ResponseStatusException exception) {
                audit.append(
                        targetNodeId,
                        action,
                        context,
                        AuthorizationDecision.DENY.code(),
                        manifestReasonCode(exception),
                        now,
                        correlationId);
                throw exception;
            }
            if (!hasAppGrant(
                    context, appNodeId, targetNodeId, action, manifestVersion, manifestHash, now))
                deny(targetNodeId, action, context, "APP_ACTION_GRANT_MISSING", now, correlationId);
        }
        audit.append(
                targetNodeId,
                action,
                context,
                AuthorizationDecision.ALLOW.code(),
                "ACTION_GRANTS_MATCHED",
                now,
                correlationId);
    }

    private void deny(
            UUID targetNodeId,
            String action,
            AuthenticatedContext context,
            String reasonCode,
            OffsetDateTime evaluatedAt,
            UUID correlationId) {
        audit.append(
                targetNodeId,
                action,
                context,
                AuthorizationDecision.DENY.code(),
                reasonCode,
                evaluatedAt,
                correlationId);
        throw new ResponseStatusException(
                HttpStatus.FORBIDDEN, "Framework authorization denied: " + reasonCode);
    }

    private boolean hasHumanGrant(
            UUID humanNodeId, UUID targetNodeId, String action, OffsetDateTime now) {
        if (humanNodeId == null) return false;

        var human = FW_NODE.as("human");
        var membership = FW_NODE_RELATION.as("membership");
        var role = FW_NODE.as("role");
        var grantRelation = FW_NODE_RELATION.as("grant_relation");
        var target = FW_NODE.as("target");

        return dsl.fetchExists(
                selectOne()
                        .from(human)
                        .join(membership)
                        .on(
                                membership
                                        .SOURCE_NODE_ID
                                        .eq(human.ID)
                                        .and(
                                                membership.SOURCE_NODE_TYPE_ID.eq(
                                                        PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                                        .and(membership.RELATION_TYPE.eq(AUTH_MEMBER_OF))
                                        .and(
                                                membership.DECLARED_BY_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID))
                                        .and(
                                                membership.STATUS.eq(
                                                        AuthorizationRelationStatus.ACTIVE.code()))
                                        .and(membership.VALID_FROM.le(now))
                                        .and(
                                                membership
                                                        .VALID_UNTIL
                                                        .isNull()
                                                        .or(membership.VALID_UNTIL.gt(now))))
                        .join(role)
                        .on(
                                role.ID
                                        .eq(membership.TARGET_NODE_ID)
                                        .and(role.TYPE_ID.eq(PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                                        .and(role.STATUS.eq(AuthorizationNodeStatus.ACTIVE.code())))
                        .join(grantRelation)
                        .on(
                                grantRelation
                                        .SOURCE_NODE_ID
                                        .eq(role.ID)
                                        .and(
                                                grantRelation.SOURCE_NODE_TYPE_ID.eq(
                                                        PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                                        .and(grantRelation.RELATION_TYPE.eq(AUTH_GRANTS_ACTION))
                                        .and(grantRelation.TARGET_NODE_ID.eq(targetNodeId))
                                        .and(
                                                grantRelation.DECLARED_BY_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID))
                                        .and(
                                                grantRelation.STATUS.eq(
                                                        AuthorizationRelationStatus.ACTIVE.code()))
                                        .and(
                                                attrText(grantRelation.ATTRIBUTES, ATTR_ACTION_ID)
                                                        .eq(action))
                                        .and(grantRelation.VALID_FROM.le(now))
                                        .and(
                                                grantRelation
                                                        .VALID_UNTIL
                                                        .isNull()
                                                        .or(grantRelation.VALID_UNTIL.gt(now))))
                        .join(target)
                        .on(
                                target.ID
                                        .eq(grantRelation.TARGET_NODE_ID)
                                        .and(
                                                target.STATUS.eq(
                                                        AuthorizationNodeStatus.ACTIVE.code())))
                        .where(
                                human.ID
                                        .eq(humanNodeId)
                                        .and(
                                                human.TYPE_ID.eq(
                                                        PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                                        .and(
                                                human.STATUS.eq(
                                                        AuthorizationNodeStatus.ACTIVE.code()))));
    }

    private UUID appNodeId(AuthenticatedContext context) {
        if (context == null
                || context.serviceNodeId() == null
                || context.clientId() == null
                || context.attributes() == null) return null;
        Object appValue = context.attributes().get("appNodeId");
        if (!(appValue instanceof String appText) || appText.isBlank()) return null;
        try {
            return UUID.fromString(appText);
        } catch (IllegalArgumentException exception) {
            return null;
        }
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

    private boolean hasAppGrant(
            AuthenticatedContext context,
            UUID appNodeId,
            UUID targetNodeId,
            String action,
            String manifestVersion,
            String manifestHash,
            OffsetDateTime now) {
        if (context.serviceNodeId() == null
                || context.clientId() == null
                || appNodeId == null
                || manifestVersion == null
                || manifestHash == null) return false;

        var app = FW_NODE.as("app");
        var grantRelation = FW_NODE_RELATION.as("grant_relation");
        var requestRelation = FW_NODE_RELATION.as("request_relation");
        var target = FW_NODE.as("target");
        var suspension = FW_NODE_RELATION.as("suspension");

        return dsl.fetchExists(
                selectOne()
                        .from(app)
                        .join(grantRelation)
                        .on(
                                grantRelation
                                        .SOURCE_NODE_ID
                                        .eq(app.ID)
                                        .and(
                                                grantRelation.SOURCE_NODE_TYPE_ID.eq(
                                                        PlatformBootstrap.APP_TYPE_ID))
                                        .and(grantRelation.RELATION_TYPE.eq(APP_GRANTS_ACTION))
                                        .and(grantRelation.TARGET_NODE_ID.eq(targetNodeId))
                                        .and(
                                                grantRelation.DECLARED_BY_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID))
                                        .and(
                                                grantRelation.STATUS.eq(
                                                        AuthorizationRelationStatus.ACTIVE.code()))
                                        .and(
                                                attrText(grantRelation.ATTRIBUTES, ATTR_ACTION_ID)
                                                        .eq(action))
                                        .and(grantRelation.VALID_FROM.le(now))
                                        .and(
                                                grantRelation
                                                        .VALID_UNTIL
                                                        .isNull()
                                                        .or(grantRelation.VALID_UNTIL.gt(now))))
                        .join(requestRelation)
                        .on(
                                uuidText(requestRelation.ID)
                                        .eq(
                                                attrText(
                                                        grantRelation.ATTRIBUTES,
                                                        ATTR_REQUEST_RELATION_ID))
                                        .and(requestRelation.SOURCE_NODE_ID.eq(app.ID))
                                        .and(
                                                requestRelation.SOURCE_NODE_TYPE_ID.eq(
                                                        PlatformBootstrap.APP_TYPE_ID))
                                        .and(requestRelation.RELATION_TYPE.eq(APP_REQUESTS_ACTION))
                                        .and(
                                                requestRelation.TARGET_NODE_ID.eq(
                                                        grantRelation.TARGET_NODE_ID))
                                        .and(requestRelation.DECLARED_BY_NODE_ID.eq(app.ID))
                                        .and(
                                                requestRelation.STATUS.eq(
                                                        AuthorizationRelationStatus.ACTIVE.code()))
                                        .and(
                                                attrText(requestRelation.ATTRIBUTES, ATTR_ACTION_ID)
                                                        .eq(
                                                                attrText(
                                                                        grantRelation.ATTRIBUTES,
                                                                        ATTR_ACTION_ID)))
                                        .and(
                                                attrText(
                                                                requestRelation.ATTRIBUTES,
                                                                ATTR_MANIFEST_VERSION)
                                                        .eq(manifestVersion))
                                        .and(
                                                attrText(
                                                                requestRelation.ATTRIBUTES,
                                                                ATTR_MANIFEST_HASH)
                                                        .eq(manifestHash))
                                        .and(requestRelation.VALID_FROM.le(now))
                                        .and(
                                                requestRelation
                                                        .VALID_UNTIL
                                                        .isNull()
                                                        .or(requestRelation.VALID_UNTIL.gt(now))))
                        .join(target)
                        .on(
                                target.ID
                                        .eq(grantRelation.TARGET_NODE_ID)
                                        .and(
                                                target.STATUS.eq(
                                                        AuthorizationNodeStatus.ACTIVE.code())))
                        .where(
                                app.ID
                                        .eq(appNodeId)
                                        .and(app.TYPE_ID.eq(PlatformBootstrap.APP_TYPE_ID))
                                        .and(app.STATUS.eq(AuthorizationNodeStatus.ACTIVE.code()))
                                        .andNotExists(
                                                selectOne()
                                                        .from(suspension)
                                                        .where(
                                                                suspension
                                                                        .SOURCE_NODE_ID
                                                                        .eq(app.ID)
                                                                        .and(
                                                                                suspension
                                                                                        .SOURCE_NODE_TYPE_ID
                                                                                        .eq(
                                                                                                PlatformBootstrap
                                                                                                        .APP_TYPE_ID))
                                                                        .and(
                                                                                suspension
                                                                                        .RELATION_TYPE
                                                                                        .eq(
                                                                                                APP_SUSPENDED))
                                                                        .and(
                                                                                suspension
                                                                                        .TARGET_NODE_ID
                                                                                        .eq(
                                                                                                PlatformBootstrap
                                                                                                        .PLATFORM_NODE_ID))
                                                                        .and(
                                                                                suspension
                                                                                        .DECLARED_BY_NODE_ID
                                                                                        .eq(
                                                                                                PlatformBootstrap
                                                                                                        .PLATFORM_NODE_ID))
                                                                        .and(
                                                                                suspension.STATUS
                                                                                        .eq(
                                                                                                AuthorizationRelationStatus
                                                                                                        .ACTIVE
                                                                                                        .code()))
                                                                        .and(
                                                                                suspension
                                                                                        .VALID_FROM
                                                                                        .le(now))
                                                                        .and(
                                                                                suspension
                                                                                        .VALID_UNTIL
                                                                                        .isNull()
                                                                                        .or(
                                                                                                suspension
                                                                                                        .VALID_UNTIL
                                                                                                        .gt(
                                                                                                                now)))))));
    }
}
