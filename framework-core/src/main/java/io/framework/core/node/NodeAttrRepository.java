package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.jooq.impl.DSL.*;

@Repository
public class NodeAttrRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeAttrRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public void ensureRow(UUID nodeId) {
        dsl.execute("INSERT INTO fw_node_attr(node_id) VALUES (?) ON CONFLICT (node_id) DO NOTHING", nodeId);
    }

    public Optional<NodeAttrDtos.NodeAttrView> find(UUID nodeId) {
        return dsl.fetch("""
            SELECT node_id,attributes,version,updated_at
            FROM fw_node_attr WHERE node_id=?
            """, nodeId).stream().findFirst().map(this::map);
    }

    public int replace(UUID nodeId, String attributes, long expectedVersion) {
        return dsl.execute("""
            UPDATE fw_node_attr
            SET attributes=?::jsonb,version=version+1,updated_at=CURRENT_TIMESTAMP
            WHERE node_id=? AND version=?
            """, attributes, nodeId, expectedVersion);
    }

    public List<NodeAttrDtos.NodeAttrView> findByNodeIds(Collection<UUID> nodeIds) {
        if (nodeIds.isEmpty()) return List.of();
        return dsl.select(field(name("node_id")), field(name("attributes")),
                field(name("version")), field(name("updated_at")))
            .from(table("fw_node_attr"))
            .where(field(name("node_id")).in(nodeIds))
            .orderBy(field(name("node_id")).asc())
            .fetch().map(this::map);
    }

    public List<NodeAttrDtos.NodeAttrView> findByTypeId(UUID typeId) {
        return dsl.fetch("""
            SELECT a.node_id,a.attributes,a.version,a.updated_at
            FROM fw_node_attr a
            JOIN fw_node n ON n.id=a.node_id
            WHERE n.type_id=? AND n.status <> 'TOMBSTONED'
            ORDER BY a.node_id
            """, typeId).map(this::map);
    }

    public boolean liveNodeExists(UUID nodeId) {
        return dsl.fetchExists(selectOne().from("fw_node")
            .where(field(name("id")).eq(nodeId).and(field(name("status")).ne("TOMBSTONED"))));
    }

    private NodeAttrDtos.NodeAttrView map(Record record) {
        return new NodeAttrDtos.NodeAttrView(record.get("node_id", UUID.class),
            json(record.get("attributes")), record.get("version", Long.class),
            timestamp(record.get("updated_at")));
    }

    private JsonNode json(Object value) {
        try { return objectMapper.readTree(value.toString()); }
        catch (Exception e) { throw new IllegalStateException("Invalid JSON stored in NodeAttr", e); }
    }

    private java.time.OffsetDateTime timestamp(Object value) {
        if (value instanceof java.time.OffsetDateTime dateTime) return dateTime;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant().atOffset(java.time.ZoneOffset.UTC);
        if (value instanceof java.time.LocalDateTime dateTime) return dateTime.atOffset(java.time.ZoneOffset.UTC);
        throw new IllegalStateException("Unsupported database timestamp type: " + value.getClass().getName());
    }
}