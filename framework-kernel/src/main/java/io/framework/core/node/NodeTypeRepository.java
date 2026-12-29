package io.framework.core.node;

import static org.jooq.impl.DSL.case_;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.core.jooq.Tables;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
public class NodeTypeRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeTypeRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public boolean activeRegistrarExists(UUID id) {
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE)
                        .where(
                                Tables.FW_NODE
                                        .ID
                                        .eq(id)
                                        .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code()))));
    }

    public void insert(
            UUID id,
            NodeTypeDtos.CreateRequest r,
            String attributes,
            String relations,
            String lifecycle,
            String parent) {
        dsl.insertInto(Tables.FW_NODE_TYPE)
                .columns(
                        Tables.FW_NODE_TYPE.ID,
                        Tables.FW_NODE_TYPE.NAMESPACE,
                        Tables.FW_NODE_TYPE.CODE,
                        Tables.FW_NODE_TYPE.NAME,
                        Tables.FW_NODE_TYPE.REGISTERED_BY_NODE_ID,
                        Tables.FW_NODE_TYPE.STATUS,
                        Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA,
                        Tables.FW_NODE_TYPE.RELATION_RULES,
                        Tables.FW_NODE_TYPE.LIFECYCLE_RULES,
                        Tables.FW_NODE_TYPE.PARENT_RULES,
                        Tables.FW_NODE_TYPE.DESCRIPTION)
                .values(
                        id,
                        r.namespace(),
                        r.code(),
                        r.name().trim(),
                        r.registeredByNodeId(),
                        NodeTypeStatus.ACTIVE.code(),
                        JSONB.valueOf(attributes),
                        JSONB.valueOf(relations),
                        JSONB.valueOf(lifecycle),
                        JSONB.valueOf(parent),
                        r.description())
                .execute();
    }

    public Optional<NodeTypeDtos.NodeTypeView> findForUpdate(UUID id) {
        return Optional.ofNullable(
                        typeSelect().where(Tables.FW_NODE_TYPE.ID.eq(id)).forUpdate().fetchOne())
                .map(this::map);
    }

    public Optional<NodeTypeDtos.NodeTypeView> findForShare(UUID id) {
        return Optional.ofNullable(
                        typeSelect().where(Tables.FW_NODE_TYPE.ID.eq(id)).forShare().fetchOne())
                .map(this::map);
    }

    public Optional<NodeTypeDtos.NodeTypeView> find(UUID id) {
        return Optional.ofNullable(typeSelect().where(Tables.FW_NODE_TYPE.ID.eq(id)).fetchOne())
                .map(this::map);
    }

    public int update(
            UUID id,
            NodeTypeDtos.UpdateRequest r,
            String attributes,
            String relations,
            String lifecycle,
            String parent) {
        JSONB attributesJson = JSONB.valueOf(attributes);
        return dsl.update(Tables.FW_NODE_TYPE)
                .set(Tables.FW_NODE_TYPE.NAME, r.name().trim())
                .set(Tables.FW_NODE_TYPE.DESCRIPTION, r.description())
                .set(Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA, attributesJson)
                .set(
                        Tables.FW_NODE_TYPE.SCHEMA_VERSION,
                        case_().when(
                                        Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA.ne(attributesJson),
                                        Tables.FW_NODE_TYPE.SCHEMA_VERSION.plus(1))
                                .otherwise(Tables.FW_NODE_TYPE.SCHEMA_VERSION))
                .set(Tables.FW_NODE_TYPE.RELATION_RULES, JSONB.valueOf(relations))
                .set(Tables.FW_NODE_TYPE.LIFECYCLE_RULES, JSONB.valueOf(lifecycle))
                .set(Tables.FW_NODE_TYPE.PARENT_RULES, JSONB.valueOf(parent))
                .set(Tables.FW_NODE_TYPE.REVISION, Tables.FW_NODE_TYPE.REVISION.plus(1))
                .set(Tables.FW_NODE_TYPE.UPDATED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_NODE_TYPE
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE_TYPE.REVISION.eq(r.expectedRevision()))
                                .and(Tables.FW_NODE_TYPE.STATUS.eq(NodeTypeStatus.ACTIVE.code())))
                .execute();
    }

    public int retire(UUID id, long expectedRevision) {
        return dsl.update(Tables.FW_NODE_TYPE)
                .set(Tables.FW_NODE_TYPE.STATUS, NodeTypeStatus.RETIRED.code())
                .set(Tables.FW_NODE_TYPE.REVISION, Tables.FW_NODE_TYPE.REVISION.plus(1))
                .set(Tables.FW_NODE_TYPE.UPDATED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_NODE_TYPE
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE_TYPE.REVISION.eq(expectedRevision))
                                .and(Tables.FW_NODE_TYPE.STATUS.eq(NodeTypeStatus.ACTIVE.code())))
                .execute();
    }

    public NodeTypeDtos.PageView list(String namespace, String status, int page, int size) {
        Condition condition = noCondition();
        if (namespace != null && !namespace.isBlank())
            condition = condition.and(Tables.FW_NODE_TYPE.NAMESPACE.eq(namespace));
        if (status != null && !status.isBlank())
            condition = condition.and(Tables.FW_NODE_TYPE.STATUS.eq(status));
        long total = dsl.fetchCount(dsl.selectFrom(Tables.FW_NODE_TYPE).where(condition));
        List<NodeTypeDtos.NodeTypeView> items =
                typeSelect()
                        .where(condition)
                        .orderBy(
                                Tables.FW_NODE_TYPE.NAMESPACE.asc(),
                                Tables.FW_NODE_TYPE.CODE.asc(),
                                Tables.FW_NODE_TYPE.ID.asc())
                        .limit(size)
                        .offset((long) page * size)
                        .fetch()
                        .map(this::map);
        return new NodeTypeDtos.PageView(items, page, size, total);
    }

    @SuppressWarnings("unchecked")
    private org.jooq.SelectJoinStep<Record> typeSelect() {
        return (org.jooq.SelectJoinStep<Record>)
                (org.jooq.SelectJoinStep<?>)
                        dsl.select(
                                        Tables.FW_NODE_TYPE.ID,
                                        Tables.FW_NODE_TYPE.NAMESPACE,
                                        Tables.FW_NODE_TYPE.CODE,
                                        Tables.FW_NODE_TYPE.NAME,
                                        Tables.FW_NODE_TYPE.REGISTERED_BY_NODE_ID,
                                        Tables.FW_NODE_TYPE.STATUS,
                                        Tables.FW_NODE_TYPE.SCHEMA_VERSION,
                                        Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA,
                                        Tables.FW_NODE_TYPE.RELATION_RULES,
                                        Tables.FW_NODE_TYPE.LIFECYCLE_RULES,
                                        Tables.FW_NODE_TYPE.PARENT_RULES,
                                        Tables.FW_NODE_TYPE.DESCRIPTION,
                                        Tables.FW_NODE_TYPE.REVISION,
                                        Tables.FW_NODE_TYPE.CREATED_AT,
                                        Tables.FW_NODE_TYPE.UPDATED_AT)
                                .from(Tables.FW_NODE_TYPE);
    }

    private NodeTypeDtos.NodeTypeView map(Record r) {
        return new NodeTypeDtos.NodeTypeView(
                r.get(Tables.FW_NODE_TYPE.ID),
                r.get(Tables.FW_NODE_TYPE.NAMESPACE),
                r.get(Tables.FW_NODE_TYPE.CODE),
                r.get(Tables.FW_NODE_TYPE.NAME),
                r.get(Tables.FW_NODE_TYPE.REGISTERED_BY_NODE_ID),
                r.get(Tables.FW_NODE_TYPE.STATUS),
                r.get(Tables.FW_NODE_TYPE.SCHEMA_VERSION),
                json(r.get(Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA)),
                json(r.get(Tables.FW_NODE_TYPE.RELATION_RULES)),
                json(r.get(Tables.FW_NODE_TYPE.LIFECYCLE_RULES)),
                json(r.get(Tables.FW_NODE_TYPE.PARENT_RULES)),
                r.get(Tables.FW_NODE_TYPE.DESCRIPTION),
                r.get(Tables.FW_NODE_TYPE.REVISION),
                r.get(Tables.FW_NODE_TYPE.CREATED_AT),
                r.get(Tables.FW_NODE_TYPE.UPDATED_AT));
    }

    private JsonNode json(Object value) {
        try {
            return objectMapper.readTree(value.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Invalid JSON stored in NodeType", e);
        }
    }
}
