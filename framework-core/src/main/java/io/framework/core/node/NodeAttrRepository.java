package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.framework.core.node.NodeTables.ATTR_ATTRIBUTES;
import static io.framework.core.node.NodeTables.ATTR_NODE_ID;
import static io.framework.core.node.NodeTables.ATTR_UPDATED_AT;
import static io.framework.core.node.NodeTables.ATTR_VERSION;
import static io.framework.core.node.NodeTables.NODE;
import static io.framework.core.node.NodeTables.NODE_ATTR;
import static io.framework.core.node.NodeTables.NODE_ID;
import static io.framework.core.node.NodeTables.NODE_STATUS;
import static io.framework.core.node.NodeTables.NODE_TYPE_ID;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.selectOne;

@Repository
public class NodeAttrRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeAttrRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public void ensureRow(UUID nodeId) {
        dsl.insertInto(NODE_ATTR)
            .columns(ATTR_NODE_ID)
            .values(nodeId)
            .onConflict(ATTR_NODE_ID)
            .doNothing()
            .execute();
    }

    public Optional<NodeAttrDtos.NodeAttrView> find(UUID nodeId) {
        return Optional.ofNullable(dsl.select(ATTR_NODE_ID, ATTR_ATTRIBUTES, ATTR_VERSION, ATTR_UPDATED_AT)
            .from(NODE_ATTR)
            .where(ATTR_NODE_ID.eq(nodeId))
            .fetchOne())
            .map(this::map);
    }

    public int replace(UUID nodeId, String attributes, long expectedVersion) {
        return dsl.update(NODE_ATTR)
            .set(ATTR_ATTRIBUTES, JSONB.valueOf(attributes))
            .set(ATTR_VERSION, ATTR_VERSION.plus(1))
            .set(ATTR_UPDATED_AT, currentOffsetDateTime())
            .where(ATTR_NODE_ID.eq(nodeId).and(ATTR_VERSION.eq(expectedVersion)))
            .execute();
    }

    public List<NodeAttrDtos.NodeAttrView> findByNodeIds(Collection<UUID> nodeIds) {
        if (nodeIds.isEmpty()) return List.of();
        return dsl.select(ATTR_NODE_ID, ATTR_ATTRIBUTES, ATTR_VERSION, ATTR_UPDATED_AT)
            .from(NODE_ATTR)
            .where(ATTR_NODE_ID.in(nodeIds))
            .orderBy(ATTR_NODE_ID.asc())
            .fetch().map(this::map);
    }

    public List<NodeAttrDtos.NodeAttrView> findByTypeId(UUID typeId) {
        var a = NODE_ATTR.as("a");
        var n = NODE.as("n");
        var aNodeId = org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("a", "node_id"), UUID.class);
        var aAttributes = org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("a", "attributes"), JSONB.class);
        var aVersion = org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("a", "version"), Long.class);
        var aUpdatedAt = org.jooq.impl.DSL.field(
            org.jooq.impl.DSL.name("a", "updated_at"), java.time.OffsetDateTime.class);
        var nId = org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("n", "id"), UUID.class);
        var nTypeId = org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("n", "type_id"), UUID.class);
        var nStatus = org.jooq.impl.DSL.field(org.jooq.impl.DSL.name("n", "status"), String.class);
        return dsl.select(aNodeId, aAttributes, aVersion, aUpdatedAt)
            .from(a)
            .join(n).on(nId.eq(aNodeId))
            .where(nTypeId.eq(typeId).and(nStatus.ne(NodeStatus.TOMBSTONED.code())))
            .orderBy(aNodeId.asc())
            .fetch().map(row -> new NodeAttrDtos.NodeAttrView(
                row.get(aNodeId), json(row.get(aAttributes)), row.get(aVersion), row.get(aUpdatedAt)));
    }

    public boolean liveNodeExists(UUID nodeId) {
        return dsl.fetchExists(selectOne().from(NODE)
            .where(NODE_ID.eq(nodeId).and(NODE_STATUS.ne(NodeStatus.TOMBSTONED.code()))));
    }

    private NodeAttrDtos.NodeAttrView map(Record record) {
        return new NodeAttrDtos.NodeAttrView(
            record.get(ATTR_NODE_ID), json(record.get(ATTR_ATTRIBUTES)),
            record.get(ATTR_VERSION), record.get(ATTR_UPDATED_AT));
    }

    private JsonNode json(Object value) {
        try {
            return objectMapper.readTree(value.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Invalid JSON stored in NodeAttr", e);
        }
    }
}
