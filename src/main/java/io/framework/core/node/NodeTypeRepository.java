package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.jooq.impl.DSL.*;

@Repository
public class NodeTypeRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeTypeRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public boolean activeRegistrarExists(UUID id) {
        return dsl.fetchExists(selectOne().from("fw_node")
            .where(field(name("id")).eq(id).and(field(name("status")).eq("ACTIVE"))));
    }

    public void insert(UUID id, NodeTypeDtos.CreateRequest r, String attributes,
                       String relations, String lifecycle, String parent) {
        dsl.execute("""
            INSERT INTO fw_node_type
              (id,namespace,code,name,registered_by_node_id,status,attributes_schema,
               relation_rules,lifecycle_rules,parent_rules,description)
            VALUES (?,?,?,?,?,'ACTIVE',?::jsonb,?::jsonb,?::jsonb,?::jsonb,?)
            """, id, r.namespace(), r.code(), r.name().trim(), r.registeredByNodeId(),
            attributes, relations, lifecycle, parent, r.description());
    }

    public Optional<NodeTypeDtos.NodeTypeView> findForUpdate(UUID id) {
        return dsl.fetch("""
            SELECT id,namespace,code,name,registered_by_node_id,status,schema_version,
                   attributes_schema,relation_rules,lifecycle_rules,parent_rules,
                   description,revision,created_at,updated_at
            FROM fw_node_type WHERE id=? FOR UPDATE
            """, id).stream().findFirst().map(this::map);
    }

    public Optional<NodeTypeDtos.NodeTypeView> findForShare(UUID id) {
        return dsl.fetch("""
            SELECT id,namespace,code,name,registered_by_node_id,status,schema_version,
                   attributes_schema,relation_rules,lifecycle_rules,parent_rules,
                   description,revision,created_at,updated_at
            FROM fw_node_type WHERE id=? FOR SHARE
            """, id).stream().findFirst().map(this::map);
    }

    public Optional<NodeTypeDtos.NodeTypeView> find(UUID id) {
        return dsl.fetch("""
            SELECT id,namespace,code,name,registered_by_node_id,status,schema_version,
                   attributes_schema,relation_rules,lifecycle_rules,parent_rules,
                   description,revision,created_at,updated_at
            FROM fw_node_type WHERE id=?
            """, id).stream().findFirst().map(this::map);
    }

    public int update(UUID id, NodeTypeDtos.UpdateRequest r, String attributes,
                      String relations, String lifecycle, String parent) {
        return dsl.execute("""
            UPDATE fw_node_type
            SET name=?, description=?, attributes_schema=?::jsonb,
                schema_version=CASE WHEN attributes_schema <> ?::jsonb THEN schema_version+1 ELSE schema_version END,
                relation_rules=?::jsonb, lifecycle_rules=?::jsonb, parent_rules=?::jsonb,
                revision=revision+1, updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=? AND status='ACTIVE'
            """, r.name().trim(), r.description(), attributes, attributes,
            relations, lifecycle, parent, id, r.expectedRevision());
    }

    public int retire(UUID id, long expectedRevision) {
        return dsl.execute("""
            UPDATE fw_node_type SET status='RETIRED',revision=revision+1,updated_at=CURRENT_TIMESTAMP
            WHERE id=? AND revision=? AND status='ACTIVE'
            """, id, expectedRevision);
    }

    public NodeTypeDtos.PageView list(String namespace, String status, int page, int size) {
        Condition condition = noCondition();
        if (namespace != null && !namespace.isBlank()) condition = condition.and(field(name("namespace")).eq(namespace));
        if (status != null && !status.isBlank()) condition = condition.and(field(name("status")).eq(status));
        long total = dsl.fetchCount(selectFrom(table("fw_node_type")).where(condition));
        List<NodeTypeDtos.NodeTypeView> items = dsl.select(
                field(name("id")), field(name("namespace")), field(name("code")), field(name("name")),
                field(name("registered_by_node_id")), field(name("status")), field(name("schema_version")),
                field(name("attributes_schema")), field(name("relation_rules")), field(name("lifecycle_rules")),
                field(name("parent_rules")), field(name("description")), field(name("revision")),
                field(name("created_at")), field(name("updated_at")))
            .from(table("fw_node_type")).where(condition)
            .orderBy(field(name("namespace")).asc(), field(name("code")).asc(), field(name("id")).asc())
            .limit(size).offset((long) page * size).fetch().map(this::map);
        return new NodeTypeDtos.PageView(items, page, size, total);
    }

    private NodeTypeDtos.NodeTypeView map(Record r) {
        return new NodeTypeDtos.NodeTypeView(
            r.get("id", UUID.class), r.get("namespace", String.class), r.get("code", String.class),
            r.get("name", String.class), r.get("registered_by_node_id", UUID.class),
            r.get("status", String.class), r.get("schema_version", Integer.class),
            json(r.get("attributes_schema")), json(r.get("relation_rules")),
            json(r.get("lifecycle_rules")), json(r.get("parent_rules")),
            r.get("description", String.class), r.get("revision", Long.class),
            timestamp(r.get("created_at")), timestamp(r.get("updated_at"))
        );
    }

    private JsonNode json(Object value) {
        try { return objectMapper.readTree(value.toString()); }
        catch (Exception e) { throw new IllegalStateException("Invalid JSON stored in NodeType", e); }
    }

    private java.time.OffsetDateTime timestamp(Object value) {
        if (value instanceof java.time.OffsetDateTime dateTime) return dateTime;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant().atOffset(java.time.ZoneOffset.UTC);
        if (value instanceof java.time.LocalDateTime dateTime) return dateTime.atOffset(java.time.ZoneOffset.UTC);
        throw new IllegalStateException("Unsupported database timestamp type: " + value.getClass().getName());
    }
}