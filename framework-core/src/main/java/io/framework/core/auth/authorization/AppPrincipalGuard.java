package io.framework.core.auth.authorization;

import io.framework.core.node.PlatformBootstrap;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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

        // Lock all three principal Nodes, their NodeTypes, and their owner/parent
        // Nodes in one ordered read. This avoids a second APP lookup with a
        // different lock order and prevents owner/parent status changing mid-check.
        List<Record> nodeRows = dsl.fetch("""
            SELECT n.id,n.status,n.revision,n.owner_node_id,n.parent_node_id,
                   owner_node.status AS owner_status,parent_node.status AS parent_status,
                   t.namespace,t.code
            FROM fw_node n
            JOIN fw_node_type t ON t.id=n.type_id
            JOIN fw_node owner_node ON owner_node.id=n.owner_node_id
            JOIN fw_node parent_node ON parent_node.id=n.parent_node_id
            WHERE n.id IN (
                SELECT target_node_id FROM fw_node_relation
                WHERE relation_type='SYS.INSTANCE_OF_APP' AND source_node_id=?
                UNION
                SELECT ?::uuid
                UNION
                SELECT ?::uuid
            )
            ORDER BY n.id
            FOR SHARE OF n,t,owner_node,parent_node
            """, instanceId, instanceId, identityId);

        Map<UUID, Record> nodes = new HashMap<>();
        for (Record row : nodeRows) nodes.put(row.get("id", UUID.class), row);
        Record instance = nodes.get(instanceId);
        Record identity = nodes.get(identityId);
        if (instance == null || identity == null
            || !validOwnedNode(instance) || !validOwnedNode(identity)
            || !"SYS".equals(instance.get("namespace", String.class))
            || !"APP_INSTANCE".equals(instance.get("code", String.class))
            || !"SYS".equals(identity.get("namespace", String.class))
            || !"SERVICE_IDENTITY".equals(identity.get("code", String.class))) {
            throw denied("Instance or SERVICE Identity is not an active Framework identity with active Owner and Parent");
        }

        List<Record> relations = dsl.fetch("""
            SELECT id,source_node_id,relation_type,target_node_id,status,valid_from,valid_until
            FROM fw_node_relation
            WHERE (
                (relation_type='SYS.INSTANCE_USES_IDENTITY' AND source_node_id=? AND target_node_id=?)
                OR
                (relation_type='SYS.INSTANCE_OF_APP' AND source_node_id=?)
                OR
                (relation_type='SYS.APP_SERVICE_IDENTITY' AND target_node_id=?)
            )
            ORDER BY id
            FOR SHARE
            """, instanceId, identityId, instanceId, identityId);

        OffsetDateTime now = OffsetDateTime.now();
        UUID appId = null;
        boolean instanceUsesIdentity = false;
        boolean appUsesIdentity = false;
        boolean instanceBelongsToApp = false;
        for (Record relation : relations) {
            if (!"ACTIVE".equals(relation.get("status", String.class))
                || relation.get("valid_from", OffsetDateTime.class).isAfter(now)) continue;
            OffsetDateTime until = relation.get("valid_until", OffsetDateTime.class);
            if (until != null && !until.isAfter(now)) continue;

            String type = relation.get("relation_type", String.class);
            UUID source = relation.get("source_node_id", UUID.class);
            UUID target = relation.get("target_node_id", UUID.class);
            if ("SYS.INSTANCE_USES_IDENTITY".equals(type)
                && instanceId.equals(source) && identityId.equals(target)) {
                instanceUsesIdentity = true;
            } else if ("SYS.INSTANCE_OF_APP".equals(type) && instanceId.equals(source)) {
                if (appId != null && !appId.equals(target)) throw denied("Instance has conflicting APP relations");
                appId = target;
                instanceBelongsToApp = true;
            } else if ("SYS.APP_SERVICE_IDENTITY".equals(type) && identityId.equals(target)) {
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
            || !"SYS".equals(app.get("namespace", String.class))
            || !"APP".equals(app.get("code", String.class))) {
            throw denied("APP identity or its Owner/Parent is not active");
        }
        if (!dsl.fetch("""
            SELECT 1
            FROM fw_node_relation
            WHERE source_node_id=? AND source_node_type_id=?
              AND relation_type='APP.SUSPENDED'
              AND target_node_id=? AND declared_by_node_id=?
              AND status='ACTIVE'
              AND valid_from<=CURRENT_TIMESTAMP
              AND (valid_until IS NULL OR valid_until>CURRENT_TIMESTAMP)
            FOR SHARE
            """, appId, PlatformBootstrap.APP_TYPE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "App is suspended");
        }

        return new PrincipalSnapshot(appId, instanceId, identityId,
            app.get("revision", Long.class), instance.get("revision", Long.class),
            identity.get("revision", Long.class));
    }

    private boolean validOwnedNode(Record row) {
        return row != null
            && "ACTIVE".equals(row.get("status", String.class))
            && row.get("owner_node_id", UUID.class) != null
            && "ACTIVE".equals(row.get("owner_status", String.class))
            && row.get("parent_node_id", UUID.class) != null
            && "ACTIVE".equals(row.get("parent_status", String.class));
    }

    private ResponseStatusException denied(String message) {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, message);
    }

    public record PrincipalSnapshot(UUID appNodeId, UUID instanceNodeId, UUID identityNodeId,
                                    long appRevision, long instanceRevision, long identityRevision) {}
}
