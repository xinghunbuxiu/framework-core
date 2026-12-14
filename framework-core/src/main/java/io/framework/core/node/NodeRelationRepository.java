package io.framework.core.node;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static io.framework.core.node.NodeCodes.ATTR_ACTION_ID;
import static io.framework.core.node.NodeCodes.AUTH_GRANTS_ACTION;
import static io.framework.core.node.NodeCodes.CARDINALITY_MANY_TO_MANY;
import static io.framework.core.node.NodeCodes.CARDINALITY_MANY_TO_ONE;
import static io.framework.core.node.NodeCodes.CARDINALITY_ONE_TO_MANY;
import static io.framework.core.node.NodeCodes.CARDINALITY_ONE_TO_ONE;
import static io.framework.core.node.NodeCodes.UNIQUENESS_GLOBAL;
import static io.framework.core.node.NodeCodes.UNIQUENESS_PER_DECLARER;
import static io.framework.core.node.NodeCodes.UNIQUENESS_PER_SOURCE;
import static io.framework.core.node.NodeTables.NODE;
import static io.framework.core.node.NodeTables.NODE_ID;
import static io.framework.core.node.NodeTables.NODE_TYPE;
import static io.framework.core.node.NodeTables.NODE_TYPE_ID;
import static io.framework.core.node.NodeTables.RELATION;
import static io.framework.core.node.NodeTables.RELATION_ALLOW_SELF;
import static io.framework.core.node.NodeTables.RELATION_ATTRIBUTES;
import static io.framework.core.node.NodeTables.RELATION_CREATED_AT;
import static io.framework.core.node.NodeTables.RELATION_DECLARED_BY_NODE_ID;
import static io.framework.core.node.NodeTables.RELATION_ID;
import static io.framework.core.node.NodeTables.RELATION_REVISION;
import static io.framework.core.node.NodeTables.RELATION_SOURCE_NODE_ID;
import static io.framework.core.node.NodeTables.RELATION_SOURCE_NODE_TYPE_ID;
import static io.framework.core.node.NodeTables.RELATION_STATUS;
import static io.framework.core.node.NodeTables.RELATION_TARGET_NODE_ID;
import static io.framework.core.node.NodeTables.RELATION_TYPE;
import static io.framework.core.node.NodeTables.RELATION_UNIQUENESS_KEY;
import static io.framework.core.node.NodeTables.RELATION_UPDATED_AT;
import static io.framework.core.node.NodeTables.RELATION_VALID_FROM;
import static io.framework.core.node.NodeTables.RELATION_VALID_UNTIL;
import static io.framework.core.node.NodeTables.TYPE_CODE;
import static io.framework.core.node.NodeTables.TYPE_ID;
import static io.framework.core.node.NodeTables.TYPE_NAMESPACE;
import static io.framework.core.node.NodeTables.attrText;
import static org.jooq.impl.DSL.count;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.function;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

@Repository
public class NodeRelationRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeRelationRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public List<ExpiredRelation> expireDue(OffsetDateTime now) {
        return dsl.update(RELATION)
            .set(RELATION_STATUS, NodeRelationStatus.EXPIRED.code())
            .set(RELATION_REVISION, RELATION_REVISION.plus(1))
            .set(RELATION_UPDATED_AT, now)
            .where(RELATION_STATUS.in(NodeRelationStatus.liveCodes())
                .and(RELATION_VALID_UNTIL.isNotNull())
                .and(RELATION_VALID_UNTIL.le(now)))
            .returning(RELATION_ID, RELATION_DECLARED_BY_NODE_ID)
            .fetch()
            .map(row -> new ExpiredRelation(row.get(RELATION_ID), row.get(RELATION_DECLARED_BY_NODE_ID)));
    }

    public int expireIfDue(UUID relationId, OffsetDateTime now) {
        return dsl.update(RELATION)
            .set(RELATION_STATUS, NodeRelationStatus.EXPIRED.code())
            .set(RELATION_REVISION, RELATION_REVISION.plus(1))
            .set(RELATION_UPDATED_AT, now)
            .where(RELATION_ID.eq(relationId)
                .and(RELATION_STATUS.in(NodeRelationStatus.liveCodes()))
                .and(RELATION_VALID_UNTIL.isNotNull())
                .and(RELATION_VALID_UNTIL.le(now)))
            .execute();
    }

    public void insert(UUID id, UUID sourceNodeTypeId, NodeRelationDtos.CreateRequest request,
                       String key, String attributes, boolean allowSelf, OffsetDateTime validFrom, OffsetDateTime now) {
        dsl.insertInto(RELATION)
            .columns(RELATION_ID, RELATION_SOURCE_NODE_ID, RELATION_SOURCE_NODE_TYPE_ID, RELATION_TYPE,
                RELATION_TARGET_NODE_ID, RELATION_DECLARED_BY_NODE_ID, RELATION_STATUS,
                RELATION_UNIQUENESS_KEY, RELATION_ATTRIBUTES, RELATION_ALLOW_SELF,
                RELATION_VALID_FROM, RELATION_VALID_UNTIL, RELATION_CREATED_AT, RELATION_UPDATED_AT)
            .values(id, request.sourceNodeId(), sourceNodeTypeId, request.relationType(),
                request.targetNodeId(), request.declaredByNodeId(), NodeRelationStatus.ACTIVE.code(),
                JSONB.valueOf(key), JSONB.valueOf(attributes), allowSelf,
                validFrom, request.validUntil(), now, now)
            .execute();
    }

    public void insertMigrated(UUID id, UUID sourceNodeTypeId, NodeRelationDtos.CreateRequest request,
                               String key, String attributes, boolean allowSelf, String status,
                               OffsetDateTime validFrom, OffsetDateTime validUntil, long revision,
                               OffsetDateTime createdAt, OffsetDateTime updatedAt) {
        dsl.insertInto(RELATION)
            .columns(RELATION_ID, RELATION_SOURCE_NODE_ID, RELATION_SOURCE_NODE_TYPE_ID, RELATION_TYPE,
                RELATION_TARGET_NODE_ID, RELATION_DECLARED_BY_NODE_ID, RELATION_STATUS,
                RELATION_UNIQUENESS_KEY, RELATION_ATTRIBUTES, RELATION_ALLOW_SELF,
                RELATION_VALID_FROM, RELATION_VALID_UNTIL, RELATION_REVISION,
                RELATION_CREATED_AT, RELATION_UPDATED_AT)
            .values(id, request.sourceNodeId(), sourceNodeTypeId, request.relationType(),
                request.targetNodeId(), request.declaredByNodeId(), status,
                JSONB.valueOf(key), JSONB.valueOf(attributes), allowSelf,
                validFrom, validUntil, revision, createdAt, updatedAt)
            .execute();
    }

    public Optional<UUID> findSourceNodeTypeId(UUID relationId) {
        return Optional.ofNullable(dsl.select(RELATION_SOURCE_NODE_TYPE_ID)
            .from(RELATION)
            .where(RELATION_ID.eq(relationId))
            .fetchOne(RELATION_SOURCE_NODE_TYPE_ID));
    }

    public Optional<NodeRelationDtos.RelationView> find(UUID id) {
        return Optional.ofNullable(relationSelect().where(RELATION_ID.eq(id)).fetchOne())
            .map(this::map);
    }

    public Optional<String> findLatestActionGrantStatus(UUID roleNodeId, UUID targetNodeId,
                                                         String actionId) {
        Record row = dsl.select(RELATION_STATUS)
            .from(RELATION)
            .where(RELATION_SOURCE_NODE_ID.eq(roleNodeId)
                .and(RELATION_TYPE.eq(AUTH_GRANTS_ACTION))
                .and(RELATION_TARGET_NODE_ID.eq(targetNodeId))
                .and(RELATION_DECLARED_BY_NODE_ID.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                .and(attrText(RELATION_ATTRIBUTES, ATTR_ACTION_ID).eq(actionId)))
            .orderBy(RELATION_CREATED_AT.desc(), RELATION_ID.desc())
            .limit(1)
            .fetchOne();
        return row == null ? Optional.empty() : Optional.of(row.get(RELATION_STATUS));
    }

    public boolean hasEffectiveActionGrant(UUID roleNodeId, UUID targetNodeId,
                                            String actionId, OffsetDateTime now) {
        return Boolean.TRUE.equals(dsl.select(exists(selectOne()
                .from(RELATION)
                .where(RELATION_SOURCE_NODE_ID.eq(roleNodeId)
                    .and(RELATION_TYPE.eq(AUTH_GRANTS_ACTION))
                    .and(RELATION_TARGET_NODE_ID.eq(targetNodeId))
                    .and(RELATION_DECLARED_BY_NODE_ID.eq(PlatformBootstrap.PLATFORM_NODE_ID))
                    .and(attrText(RELATION_ATTRIBUTES, ATTR_ACTION_ID).eq(actionId))
                    .and(RELATION_STATUS.eq(NodeRelationStatus.ACTIVE.code()))
                    .and(RELATION_VALID_FROM.le(now))
                    .and(RELATION_VALID_UNTIL.isNull().or(RELATION_VALID_UNTIL.gt(now))))))
            .fetchOne(0, Boolean.class));
    }

    public Optional<NodeRelationDtos.RelationView> findForUpdate(UUID id) {
        return Optional.ofNullable(relationSelect().where(RELATION_ID.eq(id)).forUpdate().fetchOne())
            .map(this::map);
    }

    public List<ExistingRelation> findLiveBySourceNodeType(UUID sourceNodeTypeId, OffsetDateTime now) {
        var r = RELATION.as("r");
        var targetNode = NODE.as("target_node");
        var targetType = NODE_TYPE.as("target_type");
        Field<UUID> rId = field(name("r", "id"), UUID.class);
        Field<UUID> rSourceNodeId = field(name("r", "source_node_id"), UUID.class);
        Field<String> rRelationType = field(name("r", "relation_type"), String.class);
        Field<UUID> rTargetNodeId = field(name("r", "target_node_id"), UUID.class);
        Field<UUID> rDeclaredBy = field(name("r", "declared_by_node_id"), UUID.class);
        Field<String> rStatus = field(name("r", "status"), String.class);
        Field<UUID> rSourceTypeId = field(name("r", "source_node_type_id"), UUID.class);
        Field<OffsetDateTime> rValidUntil = field(name("r", "valid_until"), OffsetDateTime.class);
        Field<JSONB> rUniquenessKey = field(name("r", "uniqueness_key"), JSONB.class);
        Field<JSONB> rAttributes = field(name("r", "attributes"), JSONB.class);
        Field<UUID> targetNodeId = field(name("target_node", "id"), UUID.class);
        Field<UUID> targetNodeTypeId = field(name("target_node", "type_id"), UUID.class);
        Field<UUID> targetTypeId = field(name("target_type", "id"), UUID.class);
        Field<String> targetNamespace = field(name("target_type", "namespace"), String.class);
        Field<String> targetCode = field(name("target_type", "code"), String.class);
        Field<String> targetTypeIdentity = field(
            "{0} || '/' || {1}", String.class, targetNamespace, targetCode).as("target_type_identity");

        return dsl.select(rId, rSourceNodeId, rRelationType, rTargetNodeId, rDeclaredBy, rStatus,
                targetTypeIdentity, rUniquenessKey, rAttributes)
            .from(r)
            .leftJoin(targetNode).on(targetNodeId.eq(rTargetNodeId))
            .leftJoin(targetType).on(targetTypeId.eq(targetNodeTypeId))
            .where(rSourceTypeId.eq(sourceNodeTypeId)
                .and(rStatus.in(NodeRelationStatus.liveCodes()))
                .and(rValidUntil.isNull().or(rValidUntil.gt(now))))
            .orderBy(rRelationType, rId)
            .fetch().map(row -> new ExistingRelation(
                row.get(rId), row.get(rSourceNodeId), row.get(rRelationType),
                row.get(rTargetNodeId), row.get(rDeclaredBy), row.get(rStatus),
                row.get(targetTypeIdentity), json(row.get(rUniquenessKey)), json(row.get(rAttributes))));
    }

    public boolean hasCardinalityViolation(UUID sourceNodeTypeId, String relationType, String cardinality,
                                           OffsetDateTime now) {
        return switch (cardinality) {
            case CARDINALITY_ONE_TO_ONE ->
                hasGroupedDuplicate(sourceNodeTypeId, relationType, RELATION_SOURCE_NODE_ID, now)
                    || hasGroupedDuplicate(sourceNodeTypeId, relationType, RELATION_TARGET_NODE_ID, now);
            case CARDINALITY_ONE_TO_MANY ->
                hasGroupedDuplicate(sourceNodeTypeId, relationType, RELATION_TARGET_NODE_ID, now);
            case CARDINALITY_MANY_TO_ONE ->
                hasGroupedDuplicate(sourceNodeTypeId, relationType, RELATION_SOURCE_NODE_ID, now);
            case CARDINALITY_MANY_TO_MANY -> false;
            default -> throw new IllegalArgumentException("Unsupported relation cardinality: " + cardinality);
        };
    }

    private boolean hasGroupedDuplicate(UUID sourceNodeTypeId, String relationType, Field<UUID> groupColumn,
                                        OffsetDateTime now) {
        return dsl.fetchExists(select(groupColumn)
            .from(RELATION)
            .where(RELATION_SOURCE_NODE_TYPE_ID.eq(sourceNodeTypeId)
                .and(RELATION_TYPE.eq(relationType))
                .and(RELATION_STATUS.in(NodeRelationStatus.liveCodes()))
                .and(RELATION_VALID_UNTIL.isNull().or(RELATION_VALID_UNTIL.gt(now))))
            .groupBy(groupColumn)
            .having(count().gt(inline(1)))
            .limit(1));
    }

    public int rewriteUniquenessKeys(UUID sourceNodeTypeId, String relationType, String mode,
                                    OffsetDateTime now) {
        Field<JSONB> base = field(
            "jsonb_build_object('mode', {0}, 'sourceNodeTypeId', {1}::text, 'relationType', {2}, 'sourceNodeId', {3}::text)",
            JSONB.class, val(mode), RELATION_SOURCE_NODE_TYPE_ID, RELATION_TYPE, RELATION_SOURCE_NODE_ID);
        Field<JSONB> withTarget = field(
            "CASE WHEN {0} <> {1} THEN jsonb_build_object('targetNodeId', {2}::text) ELSE '{}'::jsonb END",
            JSONB.class, val(mode), inline(UNIQUENESS_PER_SOURCE), RELATION_TARGET_NODE_ID);
        Field<JSONB> withDeclarer = field(
            "CASE WHEN {0} = {1} THEN jsonb_build_object('declaredByNodeId', {2}::text) ELSE '{}'::jsonb END",
            JSONB.class, val(mode), inline(UNIQUENESS_PER_DECLARER), RELATION_DECLARED_BY_NODE_ID);
        Field<JSONB> withAction = field(
            "CASE WHEN {0} IN ({1},{2},{3}) AND jsonb_typeof({4}->'actionId') = 'string' "
                + "THEN jsonb_build_object('actionId', {4}->>'actionId') ELSE '{}'::jsonb END",
            JSONB.class, RELATION_TYPE,
            inline(AUTH_GRANTS_ACTION), inline(NodeCodes.APP_GRANTS_ACTION),
            inline(NodeCodes.APP_REQUESTS_ACTION), RELATION_ATTRIBUTES);
        Field<JSONB> nextKey = field("{0} || {1} || {2} || {3}", JSONB.class,
            base, withTarget, withDeclarer, withAction);
        return dsl.update(RELATION)
            .set(RELATION_UNIQUENESS_KEY, nextKey)
            .set(RELATION_REVISION, RELATION_REVISION.plus(1))
            .set(RELATION_UPDATED_AT, now)
            .where(RELATION_SOURCE_NODE_TYPE_ID.eq(sourceNodeTypeId)
                .and(RELATION_TYPE.eq(relationType))
                .and(RELATION_STATUS.in(NodeRelationStatus.liveCodes()))
                .and(RELATION_VALID_UNTIL.isNull().or(RELATION_VALID_UNTIL.gt(now))))
            .execute();
    }

    public boolean hasUniquenessViolation(UUID sourceNodeTypeId, String relationType, String mode,
                                         OffsetDateTime now) {
        Condition live = RELATION_SOURCE_NODE_TYPE_ID.eq(sourceNodeTypeId)
            .and(RELATION_TYPE.eq(relationType))
            .and(RELATION_STATUS.in(NodeRelationStatus.liveCodes()))
            .and(RELATION_VALID_UNTIL.isNull().or(RELATION_VALID_UNTIL.gt(now)));

        Field<String> actionIdentity = NodeCodes.isActionScopedRelation(relationType)
            ? field("CASE WHEN jsonb_typeof({0}->'actionId') = 'string' THEN {0}->>'actionId' END",
                String.class, RELATION_ATTRIBUTES)
            : null;

        List<Field<?>> groupFields = switch (mode) {
            case UNIQUENESS_GLOBAL -> listOf(RELATION_SOURCE_NODE_ID, RELATION_TARGET_NODE_ID, actionIdentity);
            case UNIQUENESS_PER_SOURCE -> listOf(RELATION_SOURCE_NODE_ID, actionIdentity);
            case UNIQUENESS_PER_DECLARER -> listOf(
                RELATION_SOURCE_NODE_ID, RELATION_TARGET_NODE_ID, RELATION_DECLARED_BY_NODE_ID, actionIdentity);
            default -> throw new IllegalArgumentException("Unsupported relation uniqueness: " + mode);
        };

        return dsl.fetchExists(select(groupFields.get(0))
            .from(RELATION)
            .where(live)
            .groupBy(groupFields.toArray(Field[]::new))
            .having(count().gt(inline(1)))
            .limit(1));
    }

    private static List<Field<?>> listOf(Field<?>... fields) {
        return java.util.Arrays.stream(fields).filter(f -> f != null).toList();
    }

    public boolean hasCycle(UUID sourceNodeTypeId, String relationType, OffsetDateTime now) {
        var edges = name("edges").as(
            select(RELATION_SOURCE_NODE_ID.as("source_id"), RELATION_TARGET_NODE_ID.as("target_id"))
                .from(RELATION)
                .where(RELATION_SOURCE_NODE_TYPE_ID.eq(sourceNodeTypeId)
                    .and(RELATION_TYPE.eq(relationType))
                    .and(RELATION_STATUS.in(NodeRelationStatus.liveCodes()))
                    .and(RELATION_VALID_UNTIL.isNull().or(RELATION_VALID_UNTIL.gt(now)))));
        Field<UUID> edgeSource = field(name("edges", "source_id"), UUID.class);
        Field<UUID> edgeTarget = field(name("edges", "target_id"), UUID.class);
        Field<UUID> reachStart = field(name("reach", "start_id"), UUID.class);
        Field<UUID> reachNode = field(name("reach", "node_id"), UUID.class);
        var reach = name("reach").as(
            select(edgeSource.as("start_id"), edgeTarget.as("node_id")).from(edges)
                .union(
                    select(reachStart, edgeTarget)
                        .from(name("reach"))
                        .join(edges).on(edgeSource.eq(reachNode))));
        return dsl.withRecursive(edges, reach)
            .selectOne()
            .from(reach)
            .where(reachStart.eq(reachNode))
            .limit(1)
            .fetchOne() != null;
    }

    public record ExpiredRelation(UUID id, UUID declaredByNodeId) {}

    public record ExistingRelation(UUID id, UUID sourceNodeId, String relationType,
                                   UUID targetNodeId, UUID declaredByNodeId,
                                   String status, String targetTypeIdentity, JsonNode uniquenessKey, JsonNode attributes) {}

    public void acquireInvariantLocks(List<String> lockKeys) {
        lockKeys.stream().distinct().sorted().forEach(lockKey ->
            dsl.select(function("pg_advisory_xact_lock", Object.class,
                    function("hashtextextended", Long.class, val(lockKey), inline(0L))))
                .fetchOne());
    }

    public boolean hasLiveKey(String key, UUID excludingId, OffsetDateTime now) {
        Condition excluding = excludingId == null
            ? noCondition()
            : RELATION_ID.ne(excludingId);
        return dsl.fetchExists(selectOne().from(RELATION)
            .where(RELATION_UNIQUENESS_KEY.eq(JSONB.valueOf(key))
                .and(RELATION_STATUS.in(NodeRelationStatus.liveCodes()))
                .and(RELATION_VALID_UNTIL.isNull().or(RELATION_VALID_UNTIL.gt(now)))
                .and(excluding)));
    }

    public boolean hasCardinalityConflict(UUID sourceNodeTypeId, String relationType, UUID sourceId,
                                          UUID targetId, String cardinality, UUID excludingId, OffsetDateTime now) {
        Condition excluding = excludingId == null ? noCondition() : RELATION_ID.ne(excludingId);
        Condition live = RELATION_SOURCE_NODE_TYPE_ID.eq(sourceNodeTypeId)
            .and(RELATION_TYPE.eq(relationType))
            .and(RELATION_STATUS.in(NodeRelationStatus.liveCodes()))
            .and(RELATION_VALID_UNTIL.isNull().or(RELATION_VALID_UNTIL.gt(now)))
            .and(excluding);

        Condition endpoint = switch (cardinality) {
            case CARDINALITY_ONE_TO_ONE -> RELATION_SOURCE_NODE_ID.eq(sourceId).or(RELATION_TARGET_NODE_ID.eq(targetId));
            case CARDINALITY_ONE_TO_MANY -> RELATION_TARGET_NODE_ID.eq(targetId);
            case CARDINALITY_MANY_TO_ONE -> RELATION_SOURCE_NODE_ID.eq(sourceId);
            case CARDINALITY_MANY_TO_MANY -> null;
            default -> throw new IllegalArgumentException("Unsupported relation cardinality: " + cardinality);
        };
        if (endpoint == null) return false;
        return dsl.fetchExists(selectOne().from(RELATION).where(live.and(endpoint)));
    }

    public boolean createsCycle(UUID sourceNodeTypeId, UUID sourceId, UUID targetId, String relationType,
                                OffsetDateTime now) {
        Field<UUID> reachableNode = field(name("reachable", "node_id"), UUID.class);
        var reachable = name("reachable").as(
            select(val(targetId).as("node_id"))
                .union(
                    select(RELATION_TARGET_NODE_ID)
                        .from(RELATION)
                        .join(org.jooq.impl.DSL.table(name("reachable")).as("p"))
                        .on(RELATION_SOURCE_NODE_ID.eq(field(name("p", "node_id"), UUID.class)))
                        .where(RELATION_SOURCE_NODE_TYPE_ID.eq(sourceNodeTypeId)
                            .and(RELATION_TYPE.eq(relationType))
                            .and(RELATION_STATUS.eq(NodeRelationStatus.ACTIVE.code()))
                            .and(RELATION_VALID_FROM.le(now))
                            .and(RELATION_VALID_UNTIL.isNull().or(RELATION_VALID_UNTIL.gt(now))))));
        return dsl.withRecursive(reachable)
            .select(reachableNode)
            .from(reachable)
            .where(reachableNode.eq(sourceId))
            .fetchOne() != null;
    }

    public int updateValidity(UUID id, OffsetDateTime validUntil, long expectedRevision, OffsetDateTime now) {
        return dsl.update(RELATION)
            .set(RELATION_VALID_UNTIL, validUntil)
            .set(RELATION_REVISION, RELATION_REVISION.plus(1))
            .set(RELATION_UPDATED_AT, now)
            .where(RELATION_ID.eq(id)
                .and(RELATION_REVISION.eq(expectedRevision))
                .and(RELATION_STATUS.in(NodeRelationStatus.liveCodes())))
            .execute();
    }

    public int transition(UUID id, String fromStatus, String toStatus, long expectedRevision, OffsetDateTime now) {
        return dsl.update(RELATION)
            .set(RELATION_STATUS, toStatus)
            .set(RELATION_REVISION, RELATION_REVISION.plus(1))
            .set(RELATION_UPDATED_AT, now)
            .where(RELATION_ID.eq(id)
                .and(RELATION_STATUS.eq(fromStatus))
                .and(RELATION_REVISION.eq(expectedRevision)))
            .execute();
    }

    public NodeRelationDtos.PageView list(UUID sourceId, UUID targetId, String relationType,
                                          String status, int page, int size) {
        Condition condition = noCondition();
        if (sourceId != null) condition = condition.and(RELATION_SOURCE_NODE_ID.eq(sourceId));
        if (targetId != null) condition = condition.and(RELATION_TARGET_NODE_ID.eq(targetId));
        if (relationType != null && !relationType.isBlank())
            condition = condition.and(RELATION_TYPE.eq(relationType));
        if (status != null && !status.isBlank())
            condition = condition.and(RELATION_STATUS.eq(status));
        long total = dsl.fetchCount(dsl.selectFrom(RELATION).where(condition));
        List<NodeRelationDtos.RelationView> items = relationSelect()
            .where(condition)
            .orderBy(RELATION_CREATED_AT.desc(), RELATION_ID.asc())
            .limit(size).offset((long) page * size).fetch().map(this::map);
        return new NodeRelationDtos.PageView(items, page, size, total);
    }

    @SuppressWarnings("unchecked")
    private org.jooq.SelectJoinStep<Record> relationSelect() {
        return (org.jooq.SelectJoinStep<Record>) (org.jooq.SelectJoinStep<?>) dsl.select(
                RELATION_ID, RELATION_SOURCE_NODE_ID, RELATION_TYPE, RELATION_TARGET_NODE_ID,
                RELATION_DECLARED_BY_NODE_ID, RELATION_STATUS, RELATION_UNIQUENESS_KEY,
                RELATION_ATTRIBUTES, RELATION_VALID_FROM, RELATION_VALID_UNTIL,
                RELATION_REVISION, RELATION_CREATED_AT, RELATION_UPDATED_AT)
            .from(RELATION);
    }

    private NodeRelationDtos.RelationView map(Record r) {
        return new NodeRelationDtos.RelationView(
            r.get(RELATION_ID), r.get(RELATION_SOURCE_NODE_ID),
            r.get(RELATION_TYPE), r.get(RELATION_TARGET_NODE_ID),
            r.get(RELATION_DECLARED_BY_NODE_ID), r.get(RELATION_STATUS), false,
            json(r.get(RELATION_UNIQUENESS_KEY)), json(r.get(RELATION_ATTRIBUTES)),
            r.get(RELATION_VALID_FROM), r.get(RELATION_VALID_UNTIL), r.get(RELATION_REVISION),
            r.get(RELATION_CREATED_AT), r.get(RELATION_UPDATED_AT));
    }

    private JsonNode json(Object value) {
        try {
            return objectMapper.readTree(value.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Invalid JSON stored on NodeRelation", e);
        }
    }
}
