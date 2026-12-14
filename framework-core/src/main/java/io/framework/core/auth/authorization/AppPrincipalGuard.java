package io.framework.core.auth.authorization;

import static io.framework.core.jooq.Tables.FW_NODE;
import static io.framework.core.jooq.Tables.FW_NODE_TYPE;
import static io.framework.core.jooq.Tables.FW_NODE_RELATION;

import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Select;
import org.jooq.Table;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static io.framework.core.auth.authorization.AuthorizationCodes.APP_SUSPENDED;
import static io.framework.core.auth.authorization.AuthorizationCodes.NODE_TYPE_APP;
import static io.framework.core.auth.authorization.AuthorizationCodes.NODE_TYPE_APP_INSTANCE;
import static io.framework.core.auth.authorization.AuthorizationCodes.NODE_TYPE_NAMESPACE_SYS;
import static io.framework.core.auth.authorization.AuthorizationCodes.NODE_TYPE_SERVICE_IDENTITY;
import static io.framework.core.auth.authorization.AuthorizationCodes.SYS_APP_SERVICE_IDENTITY;
import static io.framework.core.auth.authorization.AuthorizationCodes.SYS_INSTANCE_OF_APP;
import static io.framework.core.auth.authorization.AuthorizationCodes.SYS_INSTANCE_USES_IDENTITY;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

@Component
public class AppPrincipalGuard {
    private final DSLContext dsl;

    public AppPrincipalGuard(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Transactional
    public PrincipalSnapshot validate(UUID instanceId, UUID identityId) {
        if (instanceId == null || identityId == null) {
            throw denied("Instance and SERVICE Identity are required");
        }

        Table<?> n = FW_NODE.as("n");
        Table<?> t = FW_NODE_TYPE.as("t");
        Table<?> ownerNode = FW_NODE.as("owner_node");
        Table<?> parentNode = FW_NODE.as("parent_node");

        Field<UUID> nId = field(name("n", "id"), UUID.class);
        Field<String> nStatus = field(name("n", "status"), String.class);
        Field<Long> nRevision = field(name("n", "revision"), Long.class);
        Field<UUID> nOwnerNodeId = field(name("n", "owner_node_id"), UUID.class);
        Field<UUID> nParentNodeId = field(name("n", "parent_node_id"), UUID.class);
        Field<UUID> nTypeId = field(name("n", "type_id"), UUID.class);

        Field<UUID> tId = field(name("t", "id"), UUID.class);
        Field<String> tNamespace = field(name("t", "namespace"), String.class);
        Field<String> tCode = field(name("t", "code"), String.class);

        Field<UUID> ownerId = field(name("owner_node", "id"), UUID.class);
        Field<String> ownerStatus = field(name("owner_node", "status"), String.class);
        Field<UUID> parentId = field(name("parent_node", "id"), UUID.class);
        Field<String> parentStatus = field(name("parent_node", "status"), String.class);

        // Lock all three principal Nodes, their NodeTypes, and their owner/parent
        // Nodes in one ordered read. This avoids a second APP lookup with a
        // different lock order and prevents owner/parent status changing mid-check.
        Select<org.jooq.Record1<UUID>> principalIds = select(FW_NODE_RELATION.TARGET_NODE_ID)
            .from(FW_NODE_RELATION)
            .where(FW_NODE_RELATION.RELATION_TYPE.eq(SYS_INSTANCE_OF_APP)
                .and(FW_NODE_RELATION.SOURCE_NODE_ID.eq(instanceId)))
            .union(select(val(instanceId)))
            .union(select(val(identityId)));

        var nodeRows = dsl.select(
                nId.as("id"), nStatus.as("status"), nRevision.as("revision"),
                nOwnerNodeId.as("owner_node_id"), nParentNodeId.as("parent_node_id"),
                ownerStatus.as("owner_status"), parentStatus.as("parent_status"),
                tNamespace.as("namespace"), tCode.as("code"))
            .from(n)
            .join(t).on(tId.eq(nTypeId))
            .join(ownerNode).on(ownerId.eq(nOwnerNodeId))
            .join(parentNode).on(parentId.eq(nParentNodeId))
            .where(nId.in(principalIds))
            .orderBy(nId)
            .forShare().of(n, t, ownerNode, parentNode)
            .fetch();

        Map<UUID, Record> nodes = new HashMap<>();
        for (Record row : nodeRows) nodes.put(row.get("id", UUID.class), row);
        Record instance = nodes.get(instanceId);
        Record identity = nodes.get(identityId);
        if (instance == null || identity == null
            || !validOwnedNode(instance) || !validOwnedNode(identity)
            || !NODE_TYPE_NAMESPACE_SYS.equals(instance.get("namespace", String.class))
            || !NODE_TYPE_APP_INSTANCE.equals(instance.get("code", String.class))
            || !NODE_TYPE_NAMESPACE_SYS.equals(identity.get("namespace", String.class))
            || !NODE_TYPE_SERVICE_IDENTITY.equals(identity.get("code", String.class))) {
            throw denied("Instance or SERVICE Identity is not an active Framework identity with active Owner and Parent");
        }

        Field<UUID> relationId = field(name("id"), UUID.class);
        var relations = dsl.select(
                relationId, FW_NODE_RELATION.SOURCE_NODE_ID, FW_NODE_RELATION.RELATION_TYPE, FW_NODE_RELATION.TARGET_NODE_ID,
                FW_NODE_RELATION.STATUS, FW_NODE_RELATION.VALID_FROM, FW_NODE_RELATION.VALID_UNTIL)
            .from(FW_NODE_RELATION)
            .where(FW_NODE_RELATION.RELATION_TYPE.eq(SYS_INSTANCE_USES_IDENTITY)
                    .and(FW_NODE_RELATION.SOURCE_NODE_ID.eq(instanceId))
                    .and(FW_NODE_RELATION.TARGET_NODE_ID.eq(identityId))
                .or(FW_NODE_RELATION.RELATION_TYPE.eq(SYS_INSTANCE_OF_APP)
                    .and(FW_NODE_RELATION.SOURCE_NODE_ID.eq(instanceId)))
                .or(FW_NODE_RELATION.RELATION_TYPE.eq(SYS_APP_SERVICE_IDENTITY)
                    .and(FW_NODE_RELATION.TARGET_NODE_ID.eq(identityId))))
            .orderBy(relationId)
            .forShare()
            .fetch();

        OffsetDateTime now = OffsetDateTime.now();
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
                && instanceId.equals(source) && identityId.equals(target)) {
                instanceUsesIdentity = true;
            } else if (SYS_INSTANCE_OF_APP.equals(type) && instanceId.equals(source)) {
                if (appId != null && !appId.equals(target)) throw denied("Instance has conflicting APP relations");
                appId = target;
                instanceBelongsToApp = true;
            } else if (SYS_APP_SERVICE_IDENTITY.equals(type) && identityId.equals(target)) {
                if (appId != null && !appId.equals(source)) throw denied("SERVICE Identity belongs to a different APP");
                appId = source;
                appUsesIdentity = true;
            }
        }
        if (!instanceUsesIdentity || !instanceBelongsToApp || !appUsesIdentity || appId == null) {
            throw denied("Required APP / Instance / SERVICE Identity relation chain is incomplete");
        }

        Record app = nodes.get(appId);
        if (app == null || !validOwnedNode(app)
            || !NODE_TYPE_NAMESPACE_SYS.equals(app.get("namespace", String.class))
            || !NODE_TYPE_APP.equals(app.get("code", String.class))) {
            throw denied("APP identity or its Owner/Parent is not active");
        }
        if (dsl.fetchExists(selectOne()
            .from(FW_NODE_RELATION)
            .where(FW_NODE_RELATION.SOURCE_NODE_ID.eq(appId)
                .and(FW_NODE_RELATION.SOURCE_NODE_TYPE_ID.eq(PlatformBootstrap.APP_TYPE_ID))
                .and(FW_NODE_RELATION.RELATION_TYPE.eq(APP_SUSPENDED))
                .and(FW_NODE_RELATION.TARGET_NODE_ID.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                .and(FW_NODE_RELATION.DECLARED_BY_NODE_ID.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                .and(FW_NODE_RELATION.STATUS.eq(AuthorizationRelationStatus.ACTIVE.code()))
                .and(FW_NODE_RELATION.VALID_FROM.le(currentOffsetDateTime()))
                .and(FW_NODE_RELATION.VALID_UNTIL.isNull().or(FW_NODE_RELATION.VALID_UNTIL.gt(currentOffsetDateTime()))))
            .forShare())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "App is suspended");
        }

        return new PrincipalSnapshot(appId, instanceId, identityId,
            app.get("revision", Long.class), instance.get("revision", Long.class),
            identity.get("revision", Long.class));
    }

    private boolean validOwnedNode(Record row) {
        return row != null
            && AuthorizationNodeStatus.ACTIVE.matches(row.get("status", String.class))
            && row.get("owner_node_id", UUID.class) != null
            && AuthorizationNodeStatus.ACTIVE.matches(row.get("owner_status", String.class))
            && row.get("parent_node_id", UUID.class) != null
            && AuthorizationNodeStatus.ACTIVE.matches(row.get("parent_status", String.class));
    }

    private ResponseStatusException denied(String message) {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, message);
    }

    public record PrincipalSnapshot(UUID appNodeId, UUID instanceNodeId, UUID identityNodeId,
                                    long appRevision, long instanceRevision, long identityRevision) {}
}
