package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.framework.core.node.NodeTables.NODE;
import static io.framework.core.node.NodeTables.NODE_ID;
import static io.framework.core.node.NodeTables.NODE_STATUS;
import static io.framework.core.node.NodeTables.NODE_TYPE;
import static io.framework.core.node.NodeTables.TYPE_ATTRIBUTES_SCHEMA;
import static io.framework.core.node.NodeTables.TYPE_CODE;
import static io.framework.core.node.NodeTables.TYPE_CREATED_AT;
import static io.framework.core.node.NodeTables.TYPE_DESCRIPTION;
import static io.framework.core.node.NodeTables.TYPE_ID;
import static io.framework.core.node.NodeTables.TYPE_LIFECYCLE_RULES;
import static io.framework.core.node.NodeTables.TYPE_NAME;
import static io.framework.core.node.NodeTables.TYPE_NAMESPACE;
import static io.framework.core.node.NodeTables.TYPE_PARENT_RULES;
import static io.framework.core.node.NodeTables.TYPE_REGISTERED_BY_NODE_ID;
import static io.framework.core.node.NodeTables.TYPE_RELATION_RULES;
import static io.framework.core.node.NodeTables.TYPE_REVISION;
import static io.framework.core.node.NodeTables.TYPE_SCHEMA_VERSION;
import static io.framework.core.node.NodeTables.TYPE_STATUS;
import static io.framework.core.node.NodeTables.TYPE_UPDATED_AT;
import static org.jooq.impl.DSL.case_;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.selectOne;

@Repository
public class NodeTypeRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeTypeRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public boolean activeRegistrarExists(UUID id) {
        return dsl.fetchExists(selectOne().from(NODE)
            .where(NODE_ID.eq(id).and(NODE_STATUS.eq(NodeStatus.ACTIVE.code()))));
    }

    public void insert(UUID id, NodeTypeDtos.CreateRequest r, String attributes,
                       String relations, String lifecycle, String parent) {
        dsl.insertInto(NODE_TYPE)
            .columns(TYPE_ID, TYPE_NAMESPACE, TYPE_CODE, TYPE_NAME, TYPE_REGISTERED_BY_NODE_ID,
                TYPE_STATUS, TYPE_ATTRIBUTES_SCHEMA, TYPE_RELATION_RULES, TYPE_LIFECYCLE_RULES,
                TYPE_PARENT_RULES, TYPE_DESCRIPTION)
            .values(id, r.namespace(), r.code(), r.name().trim(), r.registeredByNodeId(),
                NodeTypeStatus.ACTIVE.code(),
                JSONB.valueOf(attributes), JSONB.valueOf(relations),
                JSONB.valueOf(lifecycle), JSONB.valueOf(parent), r.description())
            .execute();
    }

    public Optional<NodeTypeDtos.NodeTypeView> findForUpdate(UUID id) {
        return Optional.ofNullable(typeSelect().where(TYPE_ID.eq(id)).forUpdate().fetchOne())
            .map(this::map);
    }

    public Optional<NodeTypeDtos.NodeTypeView> findForShare(UUID id) {
        return Optional.ofNullable(typeSelect().where(TYPE_ID.eq(id)).forShare().fetchOne())
            .map(this::map);
    }

    public Optional<NodeTypeDtos.NodeTypeView> find(UUID id) {
        return Optional.ofNullable(typeSelect().where(TYPE_ID.eq(id)).fetchOne())
            .map(this::map);
    }

    public int update(UUID id, NodeTypeDtos.UpdateRequest r, String attributes,
                      String relations, String lifecycle, String parent) {
        JSONB attributesJson = JSONB.valueOf(attributes);
        return dsl.update(NODE_TYPE)
            .set(TYPE_NAME, r.name().trim())
            .set(TYPE_DESCRIPTION, r.description())
            .set(TYPE_ATTRIBUTES_SCHEMA, attributesJson)
            .set(TYPE_SCHEMA_VERSION, case_()
                .when(TYPE_ATTRIBUTES_SCHEMA.ne(attributesJson), TYPE_SCHEMA_VERSION.plus(1))
                .otherwise(TYPE_SCHEMA_VERSION))
            .set(TYPE_RELATION_RULES, JSONB.valueOf(relations))
            .set(TYPE_LIFECYCLE_RULES, JSONB.valueOf(lifecycle))
            .set(TYPE_PARENT_RULES, JSONB.valueOf(parent))
            .set(TYPE_REVISION, TYPE_REVISION.plus(1))
            .set(TYPE_UPDATED_AT, currentOffsetDateTime())
            .where(TYPE_ID.eq(id)
                .and(TYPE_REVISION.eq(r.expectedRevision()))
                .and(TYPE_STATUS.eq(NodeTypeStatus.ACTIVE.code())))
            .execute();
    }

    public int retire(UUID id, long expectedRevision) {
        return dsl.update(NODE_TYPE)
            .set(TYPE_STATUS, NodeTypeStatus.RETIRED.code())
            .set(TYPE_REVISION, TYPE_REVISION.plus(1))
            .set(TYPE_UPDATED_AT, currentOffsetDateTime())
            .where(TYPE_ID.eq(id)
                .and(TYPE_REVISION.eq(expectedRevision))
                .and(TYPE_STATUS.eq(NodeTypeStatus.ACTIVE.code())))
            .execute();
    }

    public NodeTypeDtos.PageView list(String namespace, String status, int page, int size) {
        Condition condition = noCondition();
        if (namespace != null && !namespace.isBlank()) condition = condition.and(TYPE_NAMESPACE.eq(namespace));
        if (status != null && !status.isBlank()) condition = condition.and(TYPE_STATUS.eq(status));
        long total = dsl.fetchCount(dsl.selectFrom(NODE_TYPE).where(condition));
        List<NodeTypeDtos.NodeTypeView> items = typeSelect()
            .where(condition)
            .orderBy(TYPE_NAMESPACE.asc(), TYPE_CODE.asc(), TYPE_ID.asc())
            .limit(size).offset((long) page * size).fetch().map(this::map);
        return new NodeTypeDtos.PageView(items, page, size, total);
    }

    @SuppressWarnings("unchecked")
    private org.jooq.SelectJoinStep<Record> typeSelect() {
        return (org.jooq.SelectJoinStep<Record>) (org.jooq.SelectJoinStep<?>) dsl.select(
                TYPE_ID, TYPE_NAMESPACE, TYPE_CODE, TYPE_NAME, TYPE_REGISTERED_BY_NODE_ID,
                TYPE_STATUS, TYPE_SCHEMA_VERSION, TYPE_ATTRIBUTES_SCHEMA, TYPE_RELATION_RULES,
                TYPE_LIFECYCLE_RULES, TYPE_PARENT_RULES, TYPE_DESCRIPTION, TYPE_REVISION,
                TYPE_CREATED_AT, TYPE_UPDATED_AT)
            .from(NODE_TYPE);
    }

    private NodeTypeDtos.NodeTypeView map(Record r) {
        return new NodeTypeDtos.NodeTypeView(
            r.get(TYPE_ID), r.get(TYPE_NAMESPACE), r.get(TYPE_CODE), r.get(TYPE_NAME),
            r.get(TYPE_REGISTERED_BY_NODE_ID), r.get(TYPE_STATUS), r.get(TYPE_SCHEMA_VERSION),
            json(r.get(TYPE_ATTRIBUTES_SCHEMA)), json(r.get(TYPE_RELATION_RULES)),
            json(r.get(TYPE_LIFECYCLE_RULES)), json(r.get(TYPE_PARENT_RULES)),
            r.get(TYPE_DESCRIPTION), r.get(TYPE_REVISION),
            r.get(TYPE_CREATED_AT), r.get(TYPE_UPDATED_AT));
    }

    private JsonNode json(Object value) {
        try {
            return objectMapper.readTree(value.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Invalid JSON stored in NodeType", e);
        }
    }
}
