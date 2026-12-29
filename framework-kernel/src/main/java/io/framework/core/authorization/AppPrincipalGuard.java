package io.framework.core.authorization;

import static io.framework.core.authorization.AuthorizationCodes.APP_SUSPENDED;
import static io.framework.core.authorization.AuthorizationCodes.NODE_TYPE_APP;
import static io.framework.core.authorization.AuthorizationCodes.NODE_TYPE_APP_INSTANCE;
import static io.framework.core.authorization.AuthorizationCodes.NODE_TYPE_NAMESPACE_SYS;
import static io.framework.core.authorization.AuthorizationCodes.NODE_TYPE_SERVICE_IDENTITY;
import static io.framework.core.authorization.AuthorizationCodes.SYS_APP_SERVICE_IDENTITY;
import static io.framework.core.authorization.AuthorizationCodes.SYS_INSTANCE_OF_APP;
import static io.framework.core.authorization.AuthorizationCodes.SYS_INSTANCE_USES_IDENTITY;
import static io.framework.core.jooq.Tables.FW_NODE;
import static io.framework.core.jooq.Tables.FW_NODE_RELATION;
import static io.framework.core.jooq.Tables.FW_NODE_TYPE;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

import io.framework.core.node.PlatformBootstrap;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.Select;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AppPrincipalGuard implements io.framework.api.security.AppPrincipalVerifier {

    private final DSLContext dsl;

    private final Clock clock;

    public AppPrincipalGuard(DSLContext dsl, Clock clock) {
        this.dsl = dsl;
        this.clock = clock;
    }

    @Transactional
    public PrincipalSnapshot validate(UUID instanceId, UUID identityId) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (instanceId == null || identityId == null) {
            throw denied("Instance and SERVICE Identity are required");
        }
        var n = FW_NODE.as("n");
        var t = FW_NODE_TYPE.as("t");
        var ownerNode = FW_NODE.as("owner_node");
        var parentNode = FW_NODE.as("parent_node");
        // Lock all three principal Nodes, their NodeTypes, and their owner/parent
        // Nodes in one ordered read. This avoids a second APP lookup with a
        // different lock order and prevents owner/parent status changing mid-check.
        Select<org.jooq.Record1<UUID>> principalIds =
                select(FW_NODE_RELATION.TARGET_NODE_ID)
                        .from(FW_NODE_RELATION)
                        .where(
                                FW_NODE_RELATION
                                        .RELATION_TYPE
                                        .eq(SYS_INSTANCE_OF_APP)
                                        .and(FW_NODE_RELATION.SOURCE_NODE_ID.eq(instanceId)))
                        .union(select(val(instanceId)))
                        .union(select(val(identityId)));
        var nodeRows =
                dsl.select(
                                n.ID,
                                n.STATUS,
                                n.REVISION,
                                n.OWNER_NODE_ID,
                                n.PARENT_NODE_ID,
                                ownerNode.STATUS,
                                parentNode.STATUS,
                                t.NAMESPACE,
                                t.CODE)
                        .from(n)
                        .join(t)
                        .on(t.ID.eq(n.TYPE_ID))
                        .join(ownerNode)
                        .on(ownerNode.ID.eq(n.OWNER_NODE_ID))
                        .join(parentNode)
                        .on(parentNode.ID.eq(n.PARENT_NODE_ID))
                        .where(n.ID.in(principalIds))
                        .orderBy(n.ID)
                        .forShare()
                        .of(n, t, ownerNode, parentNode)
                        .fetch(
                                row ->
                                        new PrincipalNode(
                                                row.get(n.ID),
                                                row.get(n.STATUS),
                                                row.get(n.REVISION),
                                                row.get(n.OWNER_NODE_ID),
                                                row.get(n.PARENT_NODE_ID),
                                                row.get(ownerNode.STATUS),
                                                row.get(parentNode.STATUS),
                                                row.get(t.NAMESPACE),
                                                row.get(t.CODE)));
        Map<UUID, PrincipalNode> nodes = new HashMap<>();
        for (PrincipalNode row : nodeRows) nodes.put(row.id(), row);
        PrincipalNode instance = nodes.get(instanceId);
        PrincipalNode identity = nodes.get(identityId);
        requirePrincipalNodes(instance, identity);
        var relations =
                dsl.select(
                                FW_NODE_RELATION.ID,
                                FW_NODE_RELATION.SOURCE_NODE_ID,
                                FW_NODE_RELATION.RELATION_TYPE,
                                FW_NODE_RELATION.TARGET_NODE_ID,
                                FW_NODE_RELATION.STATUS,
                                FW_NODE_RELATION.VALID_FROM,
                                FW_NODE_RELATION.VALID_UNTIL)
                        .from(FW_NODE_RELATION)
                        .where(
                                FW_NODE_RELATION
                                        .RELATION_TYPE
                                        .eq(SYS_INSTANCE_USES_IDENTITY)
                                        .and(FW_NODE_RELATION.SOURCE_NODE_ID.eq(instanceId))
                                        .and(FW_NODE_RELATION.TARGET_NODE_ID.eq(identityId))
                                        .or(
                                                FW_NODE_RELATION
                                                        .RELATION_TYPE
                                                        .eq(SYS_INSTANCE_OF_APP)
                                                        .and(
                                                                FW_NODE_RELATION.SOURCE_NODE_ID.eq(
                                                                        instanceId)))
                                        .or(
                                                FW_NODE_RELATION
                                                        .RELATION_TYPE
                                                        .eq(SYS_APP_SERVICE_IDENTITY)
                                                        .and(
                                                                FW_NODE_RELATION.TARGET_NODE_ID.eq(
                                                                        identityId))))
                        .orderBy(FW_NODE_RELATION.ID)
                        .forShare()
                        .fetch();
        UUID appId = resolvePrincipalApp(relations, instanceId, identityId, now);
        PrincipalNode app = nodes.get(appId);
        if (app == null
                || !validOwnedNode(app)
                || !NODE_TYPE_NAMESPACE_SYS.equals(app.namespace())
                || !NODE_TYPE_APP.equals(app.code())) {
            throw denied("APP identity or its Owner/Parent is not active");
        }
        if (dsl.fetchExists(
                selectOne()
                        .from(FW_NODE_RELATION)
                        .where(
                                FW_NODE_RELATION
                                        .SOURCE_NODE_ID
                                        .eq(appId)
                                        .and(
                                                FW_NODE_RELATION.SOURCE_NODE_TYPE_ID.eq(
                                                        PlatformBootstrap.APP_TYPE_ID))
                                        .and(FW_NODE_RELATION.RELATION_TYPE.eq(APP_SUSPENDED))
                                        .and(
                                                FW_NODE_RELATION.TARGET_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID))
                                        .and(
                                                FW_NODE_RELATION.DECLARED_BY_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID))
                                        .and(
                                                FW_NODE_RELATION.STATUS.eq(
                                                        AuthorizationRelationStatus.ACTIVE.code()))
                                        .and(FW_NODE_RELATION.VALID_FROM.le(now))
                                        .and(
                                                FW_NODE_RELATION
                                                        .VALID_UNTIL
                                                        .isNull()
                                                        .or(FW_NODE_RELATION.VALID_UNTIL.gt(now))))
                        .forShare())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "App is suspended");
        }
        return new PrincipalSnapshot(
                appId,
                instanceId,
                identityId,
                app.revision(),
                instance.revision(),
                identity.revision());
    }

    private boolean validOwnedNode(PrincipalNode row) {
        return row != null
                && AuthorizationNodeStatus.ACTIVE.matches(row.status())
                && row.ownerNodeId() != null
                && AuthorizationNodeStatus.ACTIVE.matches(row.ownerStatus())
                && row.parentNodeId() != null
                && AuthorizationNodeStatus.ACTIVE.matches(row.parentStatus());
    }

    private ResponseStatusException denied(String message) {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, message);
    }

    private record PrincipalNode(
            UUID id,
            String status,
            Long revision,
            UUID ownerNodeId,
            UUID parentNodeId,
            String ownerStatus,
            String parentStatus,
            String namespace,
            String code) {}

    private void requirePrincipalNodes(PrincipalNode instance, PrincipalNode identity) {
        if (instance == null
                || identity == null
                || !validOwnedNode(instance)
                || !validOwnedNode(identity)
                || !NODE_TYPE_NAMESPACE_SYS.equals(instance.namespace())
                || !NODE_TYPE_APP_INSTANCE.equals(instance.code())
                || !NODE_TYPE_NAMESPACE_SYS.equals(identity.namespace())
                || !NODE_TYPE_SERVICE_IDENTITY.equals(identity.code())) {
            throw denied(
                    "Instance or SERVICE Identity is not an active Framework identity with active Owner and Parent");
        }
    }

    private UUID resolvePrincipalApp(
            org.jooq.Result<? extends Record> relations,
            UUID instanceId,
            UUID identityId,
            OffsetDateTime now) {
        UUID appId = null;
        boolean instanceUsesIdentity = false;
        boolean appUsesIdentity = false;
        boolean instanceBelongsToApp = false;
        for (Record relation : relations) {
            if (!AuthorizationRelationStatus.ACTIVE.matches(relation.get(FW_NODE_RELATION.STATUS))
                    || relation.get(FW_NODE_RELATION.VALID_FROM).isAfter(now)) continue;
            OffsetDateTime until = relation.get(FW_NODE_RELATION.VALID_UNTIL);
            if (until != null && !until.isAfter(now)) continue;
            String type = relation.get(FW_NODE_RELATION.RELATION_TYPE);
            UUID source = relation.get(FW_NODE_RELATION.SOURCE_NODE_ID);
            UUID target = relation.get(FW_NODE_RELATION.TARGET_NODE_ID);
            if (SYS_INSTANCE_USES_IDENTITY.equals(type)
                    && instanceId.equals(source)
                    && identityId.equals(target)) {
                instanceUsesIdentity = true;
            } else if (SYS_INSTANCE_OF_APP.equals(type) && instanceId.equals(source)) {
                if (appId != null && !appId.equals(target))
                    throw denied("Instance has conflicting APP relations");
                appId = target;
                instanceBelongsToApp = true;
            } else if (SYS_APP_SERVICE_IDENTITY.equals(type) && identityId.equals(target)) {
                if (appId != null && !appId.equals(source))
                    throw denied("SERVICE Identity belongs to a different APP");
                appId = source;
                appUsesIdentity = true;
            }
        }
        requireCompleteChain(instanceUsesIdentity, instanceBelongsToApp, appUsesIdentity, appId);
        return appId;
    }

    private void requireCompleteChain(
            boolean instanceUsesIdentity,
            boolean instanceBelongsToApp,
            boolean appUsesIdentity,
            UUID appId) {
        if (!instanceUsesIdentity || !instanceBelongsToApp || !appUsesIdentity || appId == null) {
            throw denied("Required APP / Instance / SERVICE Identity relation chain is incomplete");
        }
    }
}
