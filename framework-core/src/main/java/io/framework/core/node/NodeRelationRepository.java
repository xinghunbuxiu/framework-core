package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.jooq.impl.DSL.*;

@Repository
public class NodeRelationRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeRelationRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public List<ExpiredRelation> expireDue(OffsetDateTime now) {
        return dsl.fetch("""
            UPDATE fw_node_relation
            SET status='EXPIRED',revision=revision+1,updated_at=?::timestamptz
            WHERE status IN ('ACTIVE','SUSPENDED')
              AND valid_until IS NOT NULL AND valid_until <= ?::timestamptz
            RETURNING id,declared_by_node_id
            """, now, now).map(row -> new ExpiredRelation(
                row.get("id", UUID.class), row.get("declared_by_node_id", UUID.class)));
    }

    public int expireIfDue(UUID relationId, OffsetDateTime now) {
        return dsl.execute("""
            UPDATE fw_node_relation
            SET status='EXPIRED',revision=revision+1,updated_at=?::timestamptz
            WHERE id=? AND status IN ('ACTIVE','SUSPENDED')
              AND valid_until IS NOT NULL AND valid_until <= ?::timestamptz
            """, now, relationId, now);
    }

    public void insert(UUID id, UUID sourceNodeTypeId, NodeRelationDtos.CreateRequest request,
                       String key, String attributes, boolean allowSelf, OffsetDateTime validFrom, OffsetDateTime now) {
        dsl.execute("""
            INSERT INTO fw_node_relation
              (id,source_node_id,source_node_type_id,relation_type,target_node_id,declared_by_node_id,status,
               uniqueness_key,attributes,allow_self,valid_from,valid_until,created_at,updated_at)
            VALUES (?,?,?,?,?,?,'ACTIVE',?::jsonb,?::jsonb,?,?::timestamptz,?::timestamptz,?::timestamptz,?::timestamptz)
            """, id, request.sourceNodeId(), sourceNodeTypeId, request.relationType(), request.targetNodeId(),
            request.declaredByNodeId(), key, attributes, allowSelf, validFrom, request.validUntil(), now, now);
    }

    public void insertMigrated(UUID id, UUID sourceNodeTypeId, NodeRelationDtos.CreateRequest request,
                               String key, String attributes, boolean allowSelf, String status,
                               OffsetDateTime validFrom, OffsetDateTime validUntil, long revision,
                               OffsetDateTime createdAt, OffsetDateTime updatedAt) {
        dsl.execute("""
            INSERT INTO fw_node_relation
              (id,source_node_id,source_node_type_id,relation_type,target_node_id,declared_by_node_id,status,
               uniqueness_key,attributes,allow_self,valid_from,valid_until,revision,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,?::timestamptz,?::timestamptz, ?,?::timestamptz,?::timestamptz)
            """, id, request.sourceNodeId(), sourceNodeTypeId, request.relationType(),
            request.targetNodeId(), request.declaredByNodeId(), status, key, attributes,
            allowSelf, validFrom, validUntil, revision, createdAt, updatedAt);
    }

    public Optional<UUID> findSourceNodeTypeId(UUID relationId) {
        return dsl.fetch("SELECT source_node_type_id FROM fw_node_relation WHERE id=?", relationId)
            .stream().findFirst().map(row -> row.get("source_node_type_id", UUID.class));
    }

    public Optional<NodeRelationDtos.RelationView> find(UUID id) {
        return dsl.fetch("""
            SELECT id,source_node_id,relation_type,target_node_id,declared_by_node_id,status,
                   uniqueness_key,attributes,valid_from,valid_until,revision,created_at,updated_at
            FROM fw_node_relation WHERE id=?
            """, id).stream().findFirst().map(this::map);
    }

    public Optional<String> findLatestActionGrantStatus(UUID roleNodeId, UUID targetNodeId,
                                                         String actionId) {
        org.jooq.Record row = dsl.fetchOne("""
            SELECT status
            FROM fw_node_relation
            WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
              AND target_node_id=? AND declared_by_node_id=?
              AND attributes->>'actionId'=?
            ORDER BY created_at DESC,id DESC
            LIMIT 1
            """, roleNodeId, targetNodeId, PlatformBootstrap.PLATFORM_NODE_ID, actionId);
        return row == null ? Optional.empty() : Optional.of(row.get("status", String.class));
    }

    public boolean hasEffectiveActionGrant(UUID roleNodeId, UUID targetNodeId,
                                            String actionId, OffsetDateTime now) {
        org.jooq.Record row = dsl.fetchOne("""
            SELECT EXISTS (
                SELECT 1 FROM fw_node_relation
                WHERE source_node_id=? AND relation_type='AUTH.GRANTS_ACTION'
                  AND target_node_id=? AND declared_by_node_id=?
                  AND attributes->>'actionId'=?
                  AND status='ACTIVE'
                  AND valid_from<=?::timestamptz
                  AND (valid_until IS NULL OR valid_until>?::timestamptz)
            ) AS present
            """, roleNodeId, targetNodeId, PlatformBootstrap.PLATFORM_NODE_ID,
            actionId, now, now);
        return row.get("present", Boolean.class);
    }

    public Optional<NodeRelationDtos.RelationView> findForUpdate(UUID id) {
        return dsl.fetch("""
            SELECT id,source_node_id,relation_type,target_node_id,declared_by_node_id,status,
                   uniqueness_key,attributes,valid_from,valid_until,revision,created_at,updated_at
            FROM fw_node_relation WHERE id=? FOR UPDATE
            """, id).stream().findFirst().map(this::map);
    }

    public List<ExistingRelation> findLiveBySourceNodeType(UUID sourceNodeTypeId, OffsetDateTime now) {
        return dsl.fetch("""
            SELECT r.id,r.source_node_id,r.relation_type,r.target_node_id,r.declared_by_node_id,
                   r.status,(target_type.namespace || '/' || target_type.code) AS target_type_identity,
                   r.uniqueness_key,r.attributes
            FROM fw_node_relation r
            LEFT JOIN fw_node target_node ON target_node.id=r.target_node_id
            LEFT JOIN fw_node_type target_type ON target_type.id=target_node.type_id
            WHERE r.source_node_type_id=? AND r.status IN ('ACTIVE','SUSPENDED')
              AND (r.valid_until IS NULL OR r.valid_until > ?::timestamptz)
            ORDER BY r.relation_type,r.id
            """, sourceNodeTypeId, now).map(row -> new ExistingRelation(
                row.get("id", UUID.class),
                row.get("source_node_id", UUID.class),
                row.get("relation_type", String.class),
                row.get("target_node_id", UUID.class),
                row.get("declared_by_node_id", UUID.class),
                row.get("status", String.class),
                row.get("target_type_identity", String.class), json(row.get("uniqueness_key")),
                json(row.get("attributes"))));
    }

    public boolean hasCardinalityViolation(UUID sourceNodeTypeId, String relationType, String cardinality,
                                           OffsetDateTime now) {
        String endpointGrouping = switch (cardinality) {
            case "ONE_TO_ONE" -> null;
            case "ONE_TO_MANY" -> "target_node_id";
            case "MANY_TO_ONE" -> "source_node_id";
            case "MANY_TO_MANY" -> null;
            default -> throw new IllegalArgumentException("Unsupported relation cardinality: " + cardinality);
        };
        if ("MANY_TO_MANY".equals(cardinality)) return false;
        if ("ONE_TO_ONE".equals(cardinality)) {
            return hasGroupedDuplicate(sourceNodeTypeId, relationType, "source_node_id", now)
                || hasGroupedDuplicate(sourceNodeTypeId, relationType, "target_node_id", now);
        }
        return hasGroupedDuplicate(sourceNodeTypeId, relationType, endpointGrouping, now);
    }

    private boolean hasGroupedDuplicate(UUID sourceNodeTypeId, String relationType, String groupColumn,
                                        OffsetDateTime now) {
        String sql = """
            SELECT 1 FROM fw_node_relation
            WHERE source_node_type_id=? AND relation_type=?
              AND status IN ('ACTIVE','SUSPENDED')
              AND (valid_until IS NULL OR valid_until > ?::timestamptz)
            """ + " GROUP BY " + groupColumn + " HAVING COUNT(*) > 1 LIMIT 1";
        return !dsl.fetch(sql, sourceNodeTypeId, relationType, now).isEmpty();
    }

    public int rewriteUniquenessKeys(UUID sourceNodeTypeId, String relationType, String mode,
                                    OffsetDateTime now) {
        return dsl.execute("""
            UPDATE fw_node_relation r
            SET uniqueness_key =
                jsonb_build_object(
                    'mode', ?,
                    'sourceNodeTypeId', r.source_node_type_id::text,
                    'relationType', r.relation_type,
                    'sourceNodeId', r.source_node_id::text
                )
                || CASE WHEN ? <> 'PER_SOURCE'
                    THEN jsonb_build_object('targetNodeId', r.target_node_id::text)
                    ELSE '{}'::jsonb END
                || CASE WHEN ? = 'PER_DECLARER'
                    THEN jsonb_build_object('declaredByNodeId', r.declared_by_node_id::text)
                    ELSE '{}'::jsonb END
                || CASE WHEN r.relation_type IN ('AUTH.GRANTS_ACTION','APP.GRANTS_ACTION','APP.REQUESTS_ACTION')
                          AND jsonb_typeof(r.attributes->'actionId') = 'string'
                    THEN jsonb_build_object('actionId', r.attributes->>'actionId')
                    ELSE '{}'::jsonb END,
                revision=revision+1,updated_at=?::timestamptz
            WHERE r.source_node_type_id=? AND r.relation_type=?
              AND r.status IN ('ACTIVE','SUSPENDED')
              AND (r.valid_until IS NULL OR r.valid_until > ?::timestamptz)
            """, mode, mode, mode, now, sourceNodeTypeId, relationType, now);
    }

    public boolean hasUniquenessViolation(UUID sourceNodeTypeId, String relationType, String mode,
                                         OffsetDateTime now) {
        String actionIdentity = ("AUTH.GRANTS_ACTION".equals(relationType)
            || "APP.GRANTS_ACTION".equals(relationType)
            || "APP.REQUESTS_ACTION".equals(relationType))
            ? "CASE WHEN jsonb_typeof(attributes->'actionId') = 'string' "
                + "THEN attributes->>'actionId' END"
            : null;
        String groupColumns = switch (mode) {
            case "GLOBAL" -> "source_node_id,target_node_id";
            case "PER_SOURCE" -> "source_node_id";
            case "PER_DECLARER" -> "source_node_id,target_node_id,declared_by_node_id";
            default -> throw new IllegalArgumentException("Unsupported relation uniqueness: " + mode);
        };
        if (actionIdentity != null) groupColumns += "," + actionIdentity;
        String sql = """
            SELECT 1 FROM fw_node_relation
            WHERE source_node_type_id=? AND relation_type=?
              AND status IN ('ACTIVE','SUSPENDED')
              AND (valid_until IS NULL OR valid_until > ?::timestamptz)
            """ + " GROUP BY " + groupColumns + " HAVING COUNT(*) > 1 LIMIT 1";
        return !dsl.fetch(sql, sourceNodeTypeId, relationType, now).isEmpty();
    }

    public boolean hasCycle(UUID sourceNodeTypeId, String relationType, OffsetDateTime now) {
        return !dsl.fetch("""
            WITH RECURSIVE edges(source_id,target_id) AS (
                SELECT source_node_id,target_node_id
                FROM fw_node_relation
                WHERE source_node_type_id=? AND relation_type=?
                  AND status IN ('ACTIVE','SUSPENDED')
                  AND (valid_until IS NULL OR valid_until > ?::timestamptz)
            ),
            reach(start_id,node_id) AS (
                SELECT source_id,target_id FROM edges
                UNION
                SELECT reach.start_id,edges.target_id
                FROM reach
                JOIN edges ON edges.source_id=reach.node_id
            )
            SELECT 1 FROM reach WHERE start_id=node_id LIMIT 1
            """, sourceNodeTypeId, relationType, now).isEmpty();
    }

    public record ExpiredRelation(UUID id, UUID declaredByNodeId) {}

    public record ExistingRelation(UUID id, UUID sourceNodeId, String relationType,
                                   UUID targetNodeId, UUID declaredByNodeId,
                                   String status, String targetTypeIdentity, JsonNode uniquenessKey, JsonNode attributes) {}

    public void acquireInvariantLocks(List<String> lockKeys) {
        lockKeys.stream().distinct().sorted().forEach(lockKey ->
            dsl.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", lockKey));
    }

    public boolean hasLiveKey(String key, UUID excludingId, OffsetDateTime now) {
        return !dsl.fetch("""
            SELECT id FROM fw_node_relation
            WHERE uniqueness_key=?::jsonb AND status IN ('ACTIVE','SUSPENDED')
              AND (valid_until IS NULL OR valid_until > ?::timestamptz)
              AND (?::uuid IS NULL OR id<>?)
            """, key, now, excludingId, excludingId).isEmpty();
    }

    public boolean hasCardinalityConflict(UUID sourceNodeTypeId, String relationType, UUID sourceId,
                                          UUID targetId, String cardinality, UUID excludingId, OffsetDateTime now) {
        String endpointConstraint = switch (cardinality) {
            case "ONE_TO_ONE" -> "(source_node_id=? OR target_node_id=?)";
            case "ONE_TO_MANY" -> "target_node_id=?";
            case "MANY_TO_ONE" -> "source_node_id=?";
            case "MANY_TO_MANY" -> null;
            default -> throw new IllegalArgumentException("Unsupported relation cardinality: " + cardinality);
        };
        if (endpointConstraint == null) return false;
        UUID endpointId = "ONE_TO_MANY".equals(cardinality) ? targetId : sourceId;
        if ("ONE_TO_ONE".equals(cardinality)) endpointId = sourceId;
        String sql = """
            SELECT id FROM fw_node_relation
            WHERE source_node_type_id=? AND relation_type=? AND status IN ('ACTIVE','SUSPENDED')
              AND (valid_until IS NULL OR valid_until > ?::timestamptz)
              AND """ + " " + endpointConstraint + """
              AND (?::uuid IS NULL OR id<>?)
            """;
        if ("ONE_TO_ONE".equals(cardinality))
            return !dsl.fetch(sql, sourceNodeTypeId, relationType, now, sourceId, targetId,
                excludingId, excludingId).isEmpty();
        return !dsl.fetch(sql, sourceNodeTypeId, relationType, now, endpointId,
            excludingId, excludingId).isEmpty();
    }

    public boolean createsCycle(UUID sourceNodeTypeId, UUID sourceId, UUID targetId, String relationType,
                                OffsetDateTime now) {
        return !dsl.fetch("""
            WITH RECURSIVE reachable(node_id) AS (
                SELECT ?::uuid
                UNION
                SELECT r.target_node_id
                FROM fw_node_relation r
                JOIN reachable p ON r.source_node_id=p.node_id
                WHERE r.source_node_type_id=? AND r.relation_type=? AND r.status='ACTIVE'
                  AND r.valid_from <= ?::timestamptz
                  AND (r.valid_until IS NULL OR r.valid_until > ?::timestamptz)
            )
            SELECT node_id FROM reachable WHERE node_id=?
            """, targetId, sourceNodeTypeId, relationType, now, now, sourceId).isEmpty();
    }

    public int updateValidity(UUID id, OffsetDateTime validUntil, long expectedRevision, OffsetDateTime now) {
        return dsl.execute("""
            UPDATE fw_node_relation
            SET valid_until=?::timestamptz,revision=revision+1,updated_at=?::timestamptz
            WHERE id=? AND revision=? AND status IN ('ACTIVE','SUSPENDED')
            """, validUntil, now, id, expectedRevision);
    }

    public int transition(UUID id, String fromStatus, String toStatus, long expectedRevision, OffsetDateTime now) {
        return dsl.execute("""
            UPDATE fw_node_relation SET status=?,revision=revision+1,updated_at=?::timestamptz
            WHERE id=? AND status=? AND revision=?
            """, toStatus, now, id, fromStatus, expectedRevision);
    }

    public NodeRelationDtos.PageView list(UUID sourceId, UUID targetId, String relationType,
                                          String status, int page, int size) {
        Condition condition = noCondition();
        if (sourceId != null) condition = condition.and(field(name("source_node_id")).eq(sourceId));
        if (targetId != null) condition = condition.and(field(name("target_node_id")).eq(targetId));
        if (relationType != null && !relationType.isBlank())
            condition = condition.and(field(name("relation_type")).eq(relationType));
        if (status != null && !status.isBlank())
            condition = condition.and(field(name("status")).eq(status));
        long total = dsl.fetchCount(selectFrom(table("fw_node_relation")).where(condition));
        List<NodeRelationDtos.RelationView> items = dsl.select(
                field(name("id")), field(name("source_node_id")), field(name("relation_type")),
                field(name("target_node_id")), field(name("declared_by_node_id")), field(name("status")),
                field(name("uniqueness_key")), field(name("attributes")), field(name("valid_from")), field(name("valid_until")),
                field(name("revision")), field(name("created_at")), field(name("updated_at")))
            .from(table("fw_node_relation")).where(condition)
            .orderBy(field(name("created_at")).desc(), field(name("id")).asc())
            .limit(size).offset((long) page * size).fetch().map(this::map);
        return new NodeRelationDtos.PageView(items, page, size, total);
    }

    private NodeRelationDtos.RelationView map(Record r) {
        return new NodeRelationDtos.RelationView(
            r.get("id", UUID.class), r.get("source_node_id", UUID.class),
            r.get("relation_type", String.class), r.get("target_node_id", UUID.class),
            r.get("declared_by_node_id", UUID.class), r.get("status", String.class), false,
            json(r.get("uniqueness_key")), json(r.get("attributes")), timestamp(r.get("valid_from")),
            nullableTimestamp(r.get("valid_until")), r.get("revision", Long.class),
            timestamp(r.get("created_at")), timestamp(r.get("updated_at")));
    }

    private JsonNode json(Object value) {
        try { return objectMapper.readTree(value.toString()); }
        catch (Exception e) { throw new IllegalStateException("Invalid JSON stored on NodeRelation", e); }
    }

    private OffsetDateTime nullableTimestamp(Object value) {
        return value == null ? null : timestamp(value);
    }

    private OffsetDateTime timestamp(Object value) {
        if (value instanceof OffsetDateTime dateTime) return dateTime;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant().atOffset(java.time.ZoneOffset.UTC);
        if (value instanceof java.time.LocalDateTime dateTime) return dateTime.atOffset(java.time.ZoneOffset.UTC);
        throw new IllegalStateException("Unsupported database timestamp type: " + value.getClass().getName());
    }
}