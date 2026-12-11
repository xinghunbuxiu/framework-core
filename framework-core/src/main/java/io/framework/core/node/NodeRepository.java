package io.framework.core.node;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.jooq.impl.DSL.*;

@Repository
public class NodeRepository implements NodeAvailability {
    private final DSLContext dsl;
    public NodeRepository(DSLContext dsl) { this.dsl = dsl; }

    public boolean activeTypeExists(UUID id) {
        return dsl.fetchExists(selectOne().from("fw_node_type")
            .where(field(name("id")).eq(id).and(field(name("status")).eq("ACTIVE"))));
    }

    @Override
    public boolean isActive(UUID id) {
        return !dsl.fetch("SELECT id FROM fw_node WHERE id=? AND status='ACTIVE' FOR SHARE", id).isEmpty();
    }

    public boolean activeNodeExists(UUID id) {
        return dsl.fetchExists(selectOne().from("fw_node")
            .where(field(name("id")).eq(id).and(field(name("status")).eq("ACTIVE"))));
    }

    public boolean identityExists(UUID id) {
        return !dsl.fetch("SELECT 1 FROM fw_node WHERE id=?", id).isEmpty();
    }

    public Optional<NodeDtos.NodeView> findForUpdate(UUID id) {
        return dsl.fetch("""
            SELECT id,type_id,name,status,owner_node_id,parent_node_id,description,revision,created_at,updated_at,
                   archived_at,archived_from_status
            FROM fw_node WHERE id=? AND status <> 'TOMBSTONED' FOR UPDATE
            """, id).stream().findFirst().map(this::map);
    }

    public boolean hasActiveDependents(UUID id) {
        return dsl.fetchExists(selectOne().from("fw_node")
            .where((field(name("parent_node_id")).eq(id).or(field(name("owner_node_id")).eq(id)))
                .and(field(name("status")).in("PENDING","ACTIVE","SUSPENDED","DISABLED"))));
    }

    public boolean hasLiveDependents(UUID id) {
        return dsl.fetchExists(selectOne().from("fw_node")
            .where((field(name("parent_node_id")).eq(id).or(field(name("owner_node_id")).eq(id)))
                .and(field(name("status")).ne("TOMBSTONED"))));
    }

    public void insert(UUID id, NodeDtos.CreateRequest r, String attributes) {
        dsl.execute("""
            INSERT INTO fw_node(id,type_id,name,status,owner_node_id,parent_node_id,description)
            VALUES (?,?,?,'PENDING',?,?,?)
            """, id, r.typeId(), r.name().trim(), r.ownerNodeId(), r.parentNodeId(), r.description());
        dsl.execute("INSERT INTO fw_node_attr(node_id,attributes) VALUES (?,?::jsonb)", id, attributes);
    }

    public Optional<NodeDtos.NodeView> findForShare(UUID id) {
        return dsl.fetch("""
            SELECT id,type_id,name,status,owner_node_id,parent_node_id,description,revision,created_at,updated_at,
                   archived_at,archived_from_status
            FROM fw_node WHERE id=? AND status <> 'TOMBSTONED' FOR SHARE
            """, id).stream().findFirst().map(this::map);
    }

    public Optional<NodeDtos.NodeView> find(UUID id) {
        return dsl.fetch("""
            SELECT id,type_id,name,status,owner_node_id,parent_node_id,description,revision,created_at,updated_at,
                   archived_at,archived_from_status
            FROM fw_node WHERE id = ? AND status <> 'TOMBSTONED'
            """, id).stream().findFirst().map(this::map);
    }

    public Set<UUID> activeNodeIds(Collection<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        var idField = field(name("id"), UUID.class);
        return dsl.select(idField).from(table("fw_node"))
            .where(idField.in(ids).and(field(name("status")).eq("ACTIVE")))
            .fetch(idField).stream().collect(Collectors.toSet());
    }

    public int activatePending(UUID id, long expectedRevision) {
        return dsl.execute("""
            UPDATE fw_node SET status='ACTIVE',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=? AND status='PENDING'
            """, id, expectedRevision);
    }

    public int update(UUID id, NodeDtos.UpdateRequest r) {
        return dsl.execute("""
            UPDATE fw_node SET name=?,description=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=? AND status NOT IN ('ARCHIVED','TOMBSTONED')
            """, r.name().trim(), r.description(), id, r.expectedRevision());
    }

    public int archive(UUID id, long expectedRevision) {
        return dsl.execute("""
            UPDATE fw_node SET status='ARCHIVED',archived_from_status=status,archived_at=CURRENT_TIMESTAMP,
            revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=? AND status IN ('PENDING','ACTIVE','SUSPENDED','DISABLED')
            """, id, expectedRevision);
    }

    public int tombstone(UUID id, long expectedRevision) {
        return dsl.execute("""
            UPDATE fw_node SET status='TOMBSTONED',deleted_at=CURRENT_TIMESTAMP,
            revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=? AND status NOT IN ('ARCHIVED','TOMBSTONED')
            """, id, expectedRevision);
    }

    public NodeDtos.PageView list(UUID parentId, UUID typeId, String status, int page, int size) {
        Condition condition = field(name("status")).ne("TOMBSTONED");
        if (parentId != null) condition = condition.and(field(name("parent_node_id")).eq(parentId));
        if (typeId != null) condition = condition.and(field(name("type_id")).eq(typeId));
        if (status != null && !status.isBlank()) condition = condition.and(field(name("status")).eq(status));
        long total = dsl.fetchCount(selectFrom(table("fw_node")).where(condition));
        List<NodeDtos.NodeView> items = dsl.select(
                field(name("id")), field(name("type_id")), field(name("name")), field(name("status")),
                field(name("owner_node_id")), field(name("parent_node_id")), field(name("description")),
                field(name("revision")), field(name("created_at")), field(name("updated_at")),
                field(name("archived_at")), field(name("archived_from_status")))
            .from(table("fw_node")).where(condition)
            .orderBy(field(name("created_at")).asc(), field(name("id")).asc())
            .limit(size).offset((long) page * size).fetch().map(this::map);
        return new NodeDtos.PageView(items, page, size, total);
    }

    private NodeDtos.NodeView map(Record r) {
        return new NodeDtos.NodeView(r.get("id", UUID.class), r.get("type_id", UUID.class),
            r.get("name", String.class), r.get("status", String.class),
            r.get("owner_node_id", UUID.class), r.get("parent_node_id", UUID.class),
            r.get("description", String.class), r.get("revision", Long.class),
            toOffsetDateTime(r.get("created_at")),
            toOffsetDateTime(r.get("updated_at")),
            nullableOffsetDateTime(r.get("archived_at")), r.get("archived_from_status", String.class));
    }

    private java.time.OffsetDateTime nullableOffsetDateTime(Object value) {
        return value == null ? null : toOffsetDateTime(value);
    }

    private java.time.OffsetDateTime toOffsetDateTime(Object value) {
        if (value instanceof java.time.OffsetDateTime dateTime) return dateTime;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant().atOffset(java.time.ZoneOffset.UTC);
        if (value instanceof java.time.LocalDateTime dateTime) return dateTime.atOffset(java.time.ZoneOffset.UTC);
        throw new IllegalStateException("Unsupported database timestamp type: " + value.getClass().getName());
    }
}