package io.framework.core.auth.authorization;

import io.framework.api.app.AppManifestSnapshot;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.auth.audit.AuthorizationDecision;
import io.framework.core.auth.audit.AuthorizationDecisionAuditRepository;
import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Table;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;

import static io.framework.core.auth.authorization.AuthorizationAuthTables.NODE;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.RELATION;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.attrText;
import static io.framework.core.auth.authorization.AuthorizationAuthTables.uuidText;
import static io.framework.core.auth.authorization.AuthorizationCodes.APP_GRANTS_ACTION;
import static io.framework.core.auth.authorization.AuthorizationCodes.APP_REQUESTS_ACTION;
import static io.framework.core.auth.authorization.AuthorizationCodes.APP_SUSPENDED;
import static io.framework.core.auth.authorization.AuthorizationCodes.ATTR_ACTION_ID;
import static io.framework.core.auth.authorization.AuthorizationCodes.ATTR_MANIFEST_HASH;
import static io.framework.core.auth.authorization.AuthorizationCodes.ATTR_MANIFEST_VERSION;
import static io.framework.core.auth.authorization.AuthorizationCodes.ATTR_REQUEST_RELATION_ID;
import static io.framework.core.auth.authorization.AuthorizationCodes.AUTH_GRANTS_ACTION;
import static io.framework.core.auth.authorization.AuthorizationCodes.AUTH_MEMBER_OF;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.selectOne;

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
                audit.append(targetNodeId, action, context, AuthorizationDecision.DENY.code(),
                    manifestReasonCode(exception), now, correlationId);
                throw exception;
            }
            if (!hasAppGrant(context, appNodeId, targetNodeId, action, manifestVersion, manifestHash, now))
                deny(targetNodeId, action, context, "APP_ACTION_GRANT_MISSING", now, correlationId);
        }
        audit.append(targetNodeId, action, context, AuthorizationDecision.ALLOW.code(),
            "ACTION_GRANTS_MATCHED", now, correlationId);
    }

    private void deny(UUID targetNodeId, String action, AuthenticatedContext context,
                      String reasonCode, OffsetDateTime evaluatedAt, UUID correlationId) {
        audit.append(targetNodeId, action, context, AuthorizationDecision.DENY.code(),
            reasonCode, evaluatedAt, correlationId);
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
            "Framework authorization denied: " + reasonCode);
    }

    private boolean hasHumanGrant(UUID humanNodeId, UUID targetNodeId, String action, OffsetDateTime now) {
        if (humanNodeId == null) return false;

        Table<?> human = NODE.as("human");
        Table<?> membership = RELATION.as("membership");
        Table<?> role = NODE.as("role");
        Table<?> grantRelation = RELATION.as("grant_relation");
        Table<?> target = NODE.as("target");

        Field<UUID> humanId = field(name("human", "id"), UUID.class);
        Field<UUID> humanTypeId = field(name("human", "type_id"), UUID.class);
        Field<String> humanStatus = field(name("human", "status"), String.class);

        Field<UUID> membershipSourceNodeId = field(name("membership", "source_node_id"), UUID.class);
        Field<UUID> membershipSourceNodeTypeId =
            field(name("membership", "source_node_type_id"), UUID.class);
        Field<String> membershipRelationType = field(name("membership", "relation_type"), String.class);
        Field<UUID> membershipDeclaredByNodeId =
            field(name("membership", "declared_by_node_id"), UUID.class);
        Field<String> membershipStatus = field(name("membership", "status"), String.class);
        Field<OffsetDateTime> membershipValidFrom =
            field(name("membership", "valid_from"), OffsetDateTime.class);
        Field<OffsetDateTime> membershipValidUntil =
            field(name("membership", "valid_until"), OffsetDateTime.class);
        Field<UUID> membershipTargetNodeId = field(name("membership", "target_node_id"), UUID.class);

        Field<UUID> roleId = field(name("role", "id"), UUID.class);
        Field<UUID> roleTypeId = field(name("role", "type_id"), UUID.class);
        Field<String> roleStatus = field(name("role", "status"), String.class);

        Field<UUID> grantSourceNodeId = field(name("grant_relation", "source_node_id"), UUID.class);
        Field<UUID> grantSourceNodeTypeId =
            field(name("grant_relation", "source_node_type_id"), UUID.class);
        Field<String> grantRelationType = field(name("grant_relation", "relation_type"), String.class);
        Field<UUID> grantTargetNodeId = field(name("grant_relation", "target_node_id"), UUID.class);
        Field<UUID> grantDeclaredByNodeId =
            field(name("grant_relation", "declared_by_node_id"), UUID.class);
        Field<String> grantStatus = field(name("grant_relation", "status"), String.class);
        Field<JSONB> grantAttributes = field(name("grant_relation", "attributes"), JSONB.class);
        Field<OffsetDateTime> grantValidFrom =
            field(name("grant_relation", "valid_from"), OffsetDateTime.class);
        Field<OffsetDateTime> grantValidUntil =
            field(name("grant_relation", "valid_until"), OffsetDateTime.class);

        Field<UUID> targetId = field(name("target", "id"), UUID.class);
        Field<String> targetStatus = field(name("target", "status"), String.class);

        return dsl.fetchExists(selectOne()
            .from(human)
            .join(membership).on(membershipSourceNodeId.eq(humanId)
                .and(membershipSourceNodeTypeId.eq(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                .and(membershipRelationType.eq(AUTH_MEMBER_OF))
                .and(membershipDeclaredByNodeId.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                .and(membershipStatus.eq(AuthorizationRelationStatus.ACTIVE.code()))
                .and(membershipValidFrom.le(now))
                .and(membershipValidUntil.isNull().or(membershipValidUntil.gt(now))))
            .join(role).on(roleId.eq(membershipTargetNodeId)
                .and(roleTypeId.eq(PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                .and(roleStatus.eq(AuthorizationNodeStatus.ACTIVE.code())))
            .join(grantRelation).on(grantSourceNodeId.eq(roleId)
                .and(grantSourceNodeTypeId.eq(PlatformBootstrap.AUTH_ROLE_TYPE_ID))
                .and(grantRelationType.eq(AUTH_GRANTS_ACTION))
                .and(grantTargetNodeId.eq(targetNodeId))
                .and(grantDeclaredByNodeId.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                .and(grantStatus.eq(AuthorizationRelationStatus.ACTIVE.code()))
                .and(attrText(grantAttributes, ATTR_ACTION_ID).eq(action))
                .and(grantValidFrom.le(now))
                .and(grantValidUntil.isNull().or(grantValidUntil.gt(now))))
            .join(target).on(targetId.eq(grantTargetNodeId)
                .and(targetStatus.eq(AuthorizationNodeStatus.ACTIVE.code())))
            .where(humanId.eq(humanNodeId)
                .and(humanTypeId.eq(PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID))
                .and(humanStatus.eq(AuthorizationNodeStatus.ACTIVE.code()))));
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

        Table<?> app = NODE.as("app");
        Table<?> grantRelation = RELATION.as("grant_relation");
        Table<?> requestRelation = RELATION.as("request_relation");
        Table<?> target = NODE.as("target");
        Table<?> suspension = RELATION.as("suspension");

        Field<UUID> appId = field(name("app", "id"), UUID.class);
        Field<UUID> appTypeId = field(name("app", "type_id"), UUID.class);
        Field<String> appStatus = field(name("app", "status"), String.class);

        Field<UUID> grantSourceNodeId = field(name("grant_relation", "source_node_id"), UUID.class);
        Field<UUID> grantSourceNodeTypeId =
            field(name("grant_relation", "source_node_type_id"), UUID.class);
        Field<String> grantRelationType = field(name("grant_relation", "relation_type"), String.class);
        Field<UUID> grantTargetNodeId = field(name("grant_relation", "target_node_id"), UUID.class);
        Field<UUID> grantDeclaredByNodeId =
            field(name("grant_relation", "declared_by_node_id"), UUID.class);
        Field<String> grantStatus = field(name("grant_relation", "status"), String.class);
        Field<JSONB> grantAttributes = field(name("grant_relation", "attributes"), JSONB.class);
        Field<OffsetDateTime> grantValidFrom =
            field(name("grant_relation", "valid_from"), OffsetDateTime.class);
        Field<OffsetDateTime> grantValidUntil =
            field(name("grant_relation", "valid_until"), OffsetDateTime.class);

        Field<UUID> requestId = field(name("request_relation", "id"), UUID.class);
        Field<UUID> requestSourceNodeId = field(name("request_relation", "source_node_id"), UUID.class);
        Field<UUID> requestSourceNodeTypeId =
            field(name("request_relation", "source_node_type_id"), UUID.class);
        Field<String> requestRelationType = field(name("request_relation", "relation_type"), String.class);
        Field<UUID> requestTargetNodeId = field(name("request_relation", "target_node_id"), UUID.class);
        Field<UUID> requestDeclaredByNodeId =
            field(name("request_relation", "declared_by_node_id"), UUID.class);
        Field<String> requestStatus = field(name("request_relation", "status"), String.class);
        Field<JSONB> requestAttributes = field(name("request_relation", "attributes"), JSONB.class);
        Field<OffsetDateTime> requestValidFrom =
            field(name("request_relation", "valid_from"), OffsetDateTime.class);
        Field<OffsetDateTime> requestValidUntil =
            field(name("request_relation", "valid_until"), OffsetDateTime.class);

        Field<UUID> targetId = field(name("target", "id"), UUID.class);
        Field<String> targetStatus = field(name("target", "status"), String.class);

        Field<UUID> suspensionSourceNodeId = field(name("suspension", "source_node_id"), UUID.class);
        Field<UUID> suspensionSourceNodeTypeId =
            field(name("suspension", "source_node_type_id"), UUID.class);
        Field<String> suspensionRelationType = field(name("suspension", "relation_type"), String.class);
        Field<UUID> suspensionTargetNodeId = field(name("suspension", "target_node_id"), UUID.class);
        Field<UUID> suspensionDeclaredByNodeId =
            field(name("suspension", "declared_by_node_id"), UUID.class);
        Field<String> suspensionStatus = field(name("suspension", "status"), String.class);
        Field<OffsetDateTime> suspensionValidFrom =
            field(name("suspension", "valid_from"), OffsetDateTime.class);
        Field<OffsetDateTime> suspensionValidUntil =
            field(name("suspension", "valid_until"), OffsetDateTime.class);

        return dsl.fetchExists(selectOne()
            .from(app)
            .join(grantRelation).on(grantSourceNodeId.eq(appId)
                .and(grantSourceNodeTypeId.eq(PlatformBootstrap.APP_TYPE_ID))
                .and(grantRelationType.eq(APP_GRANTS_ACTION))
                .and(grantTargetNodeId.eq(targetNodeId))
                .and(grantDeclaredByNodeId.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                .and(grantStatus.eq(AuthorizationRelationStatus.ACTIVE.code()))
                .and(attrText(grantAttributes, ATTR_ACTION_ID).eq(action))
                .and(grantValidFrom.le(now))
                .and(grantValidUntil.isNull().or(grantValidUntil.gt(now))))
            .join(requestRelation).on(uuidText(requestId).eq(attrText(grantAttributes, ATTR_REQUEST_RELATION_ID))
                .and(requestSourceNodeId.eq(appId))
                .and(requestSourceNodeTypeId.eq(PlatformBootstrap.APP_TYPE_ID))
                .and(requestRelationType.eq(APP_REQUESTS_ACTION))
                .and(requestTargetNodeId.eq(grantTargetNodeId))
                .and(requestDeclaredByNodeId.eq(appId))
                .and(requestStatus.eq(AuthorizationRelationStatus.ACTIVE.code()))
                .and(attrText(requestAttributes, ATTR_ACTION_ID).eq(attrText(grantAttributes, ATTR_ACTION_ID)))
                .and(attrText(requestAttributes, ATTR_MANIFEST_VERSION).eq(manifestVersion))
                .and(attrText(requestAttributes, ATTR_MANIFEST_HASH).eq(manifestHash))
                .and(requestValidFrom.le(now))
                .and(requestValidUntil.isNull().or(requestValidUntil.gt(now))))
            .join(target).on(targetId.eq(grantTargetNodeId)
                .and(targetStatus.eq(AuthorizationNodeStatus.ACTIVE.code())))
            .where(appId.eq(appNodeId)
                .and(appTypeId.eq(PlatformBootstrap.APP_TYPE_ID))
                .and(appStatus.eq(AuthorizationNodeStatus.ACTIVE.code()))
                .andNotExists(selectOne()
                    .from(suspension)
                    .where(suspensionSourceNodeId.eq(appId)
                        .and(suspensionSourceNodeTypeId.eq(PlatformBootstrap.APP_TYPE_ID))
                        .and(suspensionRelationType.eq(APP_SUSPENDED))
                        .and(suspensionTargetNodeId.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                        .and(suspensionDeclaredByNodeId.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                        .and(suspensionStatus.eq(AuthorizationRelationStatus.ACTIVE.code()))
                        .and(suspensionValidFrom.le(now))
                        .and(suspensionValidUntil.isNull().or(suspensionValidUntil.gt(now)))))));
    }

}
