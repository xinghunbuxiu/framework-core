package io.framework.core.node;

import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.selectOne;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.core.jooq.Tables;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
public class NodeAttrRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeAttrRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public void ensureRow(UUID nodeId) {
        dsl.insertInto(Tables.FW_NODE_ATTR)
                .columns(Tables.FW_NODE_ATTR.NODE_ID)
                .values(nodeId)
                .onConflict(Tables.FW_NODE_ATTR.NODE_ID)
                .doNothing()
                .execute();
    }

    public Optional<NodeAttrDtos.NodeAttrView> find(UUID nodeId) {
        return Optional.ofNullable(
                        dsl.select(
                                        Tables.FW_NODE_ATTR.NODE_ID,
                                        Tables.FW_NODE_ATTR.ATTRIBUTES,
                                        Tables.FW_NODE_ATTR.VERSION,
                                        Tables.FW_NODE_ATTR.UPDATED_AT)
                                .from(Tables.FW_NODE_ATTR)
                                .where(Tables.FW_NODE_ATTR.NODE_ID.eq(nodeId))
                                .fetchOne())
                .map(this::map);
    }

    public int replace(UUID nodeId, String attributes, long expectedVersion) {
        return dsl.update(Tables.FW_NODE_ATTR)
                .set(Tables.FW_NODE_ATTR.ATTRIBUTES, JSONB.valueOf(attributes))
                .set(Tables.FW_NODE_ATTR.VERSION, Tables.FW_NODE_ATTR.VERSION.plus(1))
                .set(Tables.FW_NODE_ATTR.UPDATED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_NODE_ATTR
                                .NODE_ID
                                .eq(nodeId)
                                .and(Tables.FW_NODE_ATTR.VERSION.eq(expectedVersion)))
                .execute();
    }

    public List<NodeAttrDtos.NodeAttrView> findByNodeIds(Collection<UUID> nodeIds) {
        if (nodeIds.isEmpty()) return List.of();
        return dsl.select(
                        Tables.FW_NODE_ATTR.NODE_ID,
                        Tables.FW_NODE_ATTR.ATTRIBUTES,
                        Tables.FW_NODE_ATTR.VERSION,
                        Tables.FW_NODE_ATTR.UPDATED_AT)
                .from(Tables.FW_NODE_ATTR)
                .where(Tables.FW_NODE_ATTR.NODE_ID.in(nodeIds))
                .orderBy(Tables.FW_NODE_ATTR.NODE_ID.asc())
                .fetch()
                .map(this::map);
    }

    public List<NodeAttrDtos.NodeAttrView> findByTypeId(UUID typeId) {
        var a = Tables.FW_NODE_ATTR.as("a");
        var n = Tables.FW_NODE.as("n");
        return dsl.select(a.NODE_ID, a.ATTRIBUTES, a.VERSION, a.UPDATED_AT)
                .from(a)
                .join(n)
                .on(n.ID.eq(a.NODE_ID))
                .where(n.TYPE_ID.eq(typeId).and(n.STATUS.ne(NodeStatus.TOMBSTONED.code())))
                .orderBy(a.NODE_ID.asc())
                .fetch()
                .map(
                        row ->
                                new NodeAttrDtos.NodeAttrView(
                                        row.get(a.NODE_ID),
                                        json(row.get(a.ATTRIBUTES)),
                                        row.get(a.VERSION),
                                        row.get(a.UPDATED_AT)));
    }

    public boolean liveNodeExists(UUID nodeId) {
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE)
                        .where(
                                Tables.FW_NODE
                                        .ID
                                        .eq(nodeId)
                                        .and(
                                                Tables.FW_NODE.STATUS.ne(
                                                        NodeStatus.TOMBSTONED.code()))));
    }

    private NodeAttrDtos.NodeAttrView map(Record record) {
        return new NodeAttrDtos.NodeAttrView(
                record.get(Tables.FW_NODE_ATTR.NODE_ID),
                        json(record.get(Tables.FW_NODE_ATTR.ATTRIBUTES)),
                record.get(Tables.FW_NODE_ATTR.VERSION),
                        record.get(Tables.FW_NODE_ATTR.UPDATED_AT));
    }

    private JsonNode json(Object value) {
        try {
            return objectMapper.readTree(value.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Invalid JSON stored in NodeAttr", e);
        }
    }
}
