package io.framework.core.node;

import static io.framework.core.database.JooqExpressions.attrText;
import static io.framework.core.node.NodeCodes.ATTR_ACTION_ID;
import static io.framework.core.node.NodeCodes.AUTH_GRANTS_ACTION;
import static io.framework.core.node.NodeCodes.CARDINALITY_MANY_TO_MANY;
import static io.framework.core.node.NodeCodes.CARDINALITY_MANY_TO_ONE;
import static io.framework.core.node.NodeCodes.CARDINALITY_ONE_TO_MANY;
import static io.framework.core.node.NodeCodes.CARDINALITY_ONE_TO_ONE;
import static io.framework.core.node.NodeCodes.UNIQUENESS_GLOBAL;
import static io.framework.core.node.NodeCodes.UNIQUENESS_PER_DECLARER;
import static io.framework.core.node.NodeCodes.UNIQUENESS_PER_SOURCE;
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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.jooq.Tables;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
public class NodeRelationRepository {
    private final DSLContext dsl;
    private final ObjectMapper objectMapper;

    public NodeRelationRepository(DSLContext dsl, ObjectMapper objectMapper) {
        this.dsl = dsl;
        this.objectMapper = objectMapper;
    }

    public List<ExpiredRelation> expireDue(OffsetDateTime now) {
        return dsl.update(Tables.FW_NODE_RELATION)
                .set(Tables.FW_NODE_RELATION.STATUS, NodeRelationStatus.EXPIRED.code())
                .set(Tables.FW_NODE_RELATION.REVISION, Tables.FW_NODE_RELATION.REVISION.plus(1))
                .set(Tables.FW_NODE_RELATION.UPDATED_AT, now)
                .where(
                        Tables.FW_NODE_RELATION
                                .STATUS
                                .in(NodeRelationStatus.liveCodes())
                                .and(Tables.FW_NODE_RELATION.VALID_UNTIL.isNotNull())
                                .and(Tables.FW_NODE_RELATION.VALID_UNTIL.le(now)))
                .returning(Tables.FW_NODE_RELATION.ID, Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID)
                .fetch()
                .map(
                        row ->
                                new ExpiredRelation(
                                        row.get(Tables.FW_NODE_RELATION.ID),
                                        row.get(Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID)));
    }

    public int expireIfDue(UUID relationId, OffsetDateTime now) {
        return dsl.update(Tables.FW_NODE_RELATION)
                .set(Tables.FW_NODE_RELATION.STATUS, NodeRelationStatus.EXPIRED.code())
                .set(Tables.FW_NODE_RELATION.REVISION, Tables.FW_NODE_RELATION.REVISION.plus(1))
                .set(Tables.FW_NODE_RELATION.UPDATED_AT, now)
                .where(
                        Tables.FW_NODE_RELATION
                                .ID
                                .eq(relationId)
                                .and(
                                        Tables.FW_NODE_RELATION.STATUS.in(
                                                NodeRelationStatus.liveCodes()))
                                .and(Tables.FW_NODE_RELATION.VALID_UNTIL.isNotNull())
                                .and(Tables.FW_NODE_RELATION.VALID_UNTIL.le(now)))
                .execute();
    }

    public void insert(
            UUID id,
            UUID sourceNodeTypeId,
            NodeRelationDtos.CreateRequest request,
            String key,
            String attributes,
            boolean allowSelf,
            OffsetDateTime validFrom,
            OffsetDateTime now) {
        dsl.insertInto(Tables.FW_NODE_RELATION)
                .columns(
                        Tables.FW_NODE_RELATION.ID,
                        Tables.FW_NODE_RELATION.SOURCE_NODE_ID,
                        Tables.FW_NODE_RELATION.SOURCE_NODE_TYPE_ID,
                        Tables.FW_NODE_RELATION.RELATION_TYPE,
                        Tables.FW_NODE_RELATION.TARGET_NODE_ID,
                        Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID,
                        Tables.FW_NODE_RELATION.STATUS,
                        Tables.FW_NODE_RELATION.UNIQUENESS_KEY,
                        Tables.FW_NODE_RELATION.ATTRIBUTES,
                        Tables.FW_NODE_RELATION.ALLOW_SELF,
                        Tables.FW_NODE_RELATION.VALID_FROM,
                        Tables.FW_NODE_RELATION.VALID_UNTIL,
                        Tables.FW_NODE_RELATION.CREATED_AT,
                        Tables.FW_NODE_RELATION.UPDATED_AT)
                .values(
                        id,
                        request.sourceNodeId(),
                        sourceNodeTypeId,
                        request.relationType(),
                        request.targetNodeId(),
                        request.declaredByNodeId(),
                        NodeRelationStatus.ACTIVE.code(),
                        JSONB.valueOf(key),
                        JSONB.valueOf(attributes),
                        allowSelf,
                        validFrom,
                        request.validUntil(),
                        now,
                        now)
                .execute();
    }

    public void insertMigrated(
            UUID id,
            UUID sourceNodeTypeId,
            NodeRelationDtos.CreateRequest request,
            String key,
            String attributes,
            boolean allowSelf,
            String status,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
        dsl.insertInto(Tables.FW_NODE_RELATION)
                .columns(
                        Tables.FW_NODE_RELATION.ID,
                        Tables.FW_NODE_RELATION.SOURCE_NODE_ID,
                        Tables.FW_NODE_RELATION.SOURCE_NODE_TYPE_ID,
                        Tables.FW_NODE_RELATION.RELATION_TYPE,
                        Tables.FW_NODE_RELATION.TARGET_NODE_ID,
                        Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID,
                        Tables.FW_NODE_RELATION.STATUS,
                        Tables.FW_NODE_RELATION.UNIQUENESS_KEY,
                        Tables.FW_NODE_RELATION.ATTRIBUTES,
                        Tables.FW_NODE_RELATION.ALLOW_SELF,
                        Tables.FW_NODE_RELATION.VALID_FROM,
                        Tables.FW_NODE_RELATION.VALID_UNTIL,
                        Tables.FW_NODE_RELATION.REVISION,
                        Tables.FW_NODE_RELATION.CREATED_AT,
                        Tables.FW_NODE_RELATION.UPDATED_AT)
                .values(
                        id,
                        request.sourceNodeId(),
                        sourceNodeTypeId,
                        request.relationType(),
                        request.targetNodeId(),
                        request.declaredByNodeId(),
                        status,
                        JSONB.valueOf(key),
                        JSONB.valueOf(attributes),
                        allowSelf,
                        validFrom,
                        validUntil,
                        revision,
                        createdAt,
                        updatedAt)
                .execute();
    }

    public Optional<UUID> findSourceNodeTypeId(UUID relationId) {
        return Optional.ofNullable(
                dsl.select(Tables.FW_NODE_RELATION.SOURCE_NODE_TYPE_ID)
                        .from(Tables.FW_NODE_RELATION)
                        .where(Tables.FW_NODE_RELATION.ID.eq(relationId))
                        .fetchOne(Tables.FW_NODE_RELATION.SOURCE_NODE_TYPE_ID));
    }

    public Optional<NodeRelationDtos.RelationView> find(UUID id) {
        return Optional.ofNullable(
                        relationSelect().where(Tables.FW_NODE_RELATION.ID.eq(id)).fetchOne())
                .map(this::map);
    }

    public Optional<String> findLatestActionGrantStatus(
            UUID roleNodeId, UUID targetNodeId, String actionId) {
        Record row =
                dsl.select(Tables.FW_NODE_RELATION.STATUS)
                        .from(Tables.FW_NODE_RELATION)
                        .where(
                                Tables.FW_NODE_RELATION
                                        .SOURCE_NODE_ID
                                        .eq(roleNodeId)
                                        .and(
                                                Tables.FW_NODE_RELATION.RELATION_TYPE.eq(
                                                        AUTH_GRANTS_ACTION))
                                        .and(
                                                Tables.FW_NODE_RELATION.TARGET_NODE_ID.eq(
                                                        targetNodeId))
                                        .and(
                                                Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID.eq(
                                                        PlatformBootstrap.PLATFORM_NODE_ID))
                                        .and(
                                                attrText(
                                                                Tables.FW_NODE_RELATION.ATTRIBUTES,
                                                                ATTR_ACTION_ID)
                                                        .eq(actionId)))
                        .orderBy(
                                Tables.FW_NODE_RELATION.CREATED_AT.desc(),
                                Tables.FW_NODE_RELATION.ID.desc())
                        .limit(1)
                        .fetchOne();
        return row == null
                ? Optional.empty()
                : Optional.of(row.get(Tables.FW_NODE_RELATION.STATUS));
    }

    public boolean hasEffectiveActionGrant(
            UUID roleNodeId, UUID targetNodeId, String actionId, OffsetDateTime now) {
        return Boolean.TRUE.equals(
                dsl.select(
                                exists(
                                        selectOne()
                                                .from(Tables.FW_NODE_RELATION)
                                                .where(
                                                        Tables.FW_NODE_RELATION
                                                                .SOURCE_NODE_ID
                                                                .eq(roleNodeId)
                                                                .and(
                                                                        Tables.FW_NODE_RELATION
                                                                                .RELATION_TYPE.eq(
                                                                                AUTH_GRANTS_ACTION))
                                                                .and(
                                                                        Tables.FW_NODE_RELATION
                                                                                .TARGET_NODE_ID.eq(
                                                                                targetNodeId))
                                                                .and(
                                                                        Tables.FW_NODE_RELATION
                                                                                .DECLARED_BY_NODE_ID
                                                                                .eq(
                                                                                        PlatformBootstrap
                                                                                                .PLATFORM_NODE_ID))
                                                                .and(
                                                                        attrText(
                                                                                        Tables
                                                                                                .FW_NODE_RELATION
                                                                                                .ATTRIBUTES,
                                                                                        ATTR_ACTION_ID)
                                                                                .eq(actionId))
                                                                .and(
                                                                        Tables.FW_NODE_RELATION
                                                                                .STATUS.eq(
                                                                                NodeRelationStatus
                                                                                        .ACTIVE
                                                                                        .code()))
                                                                .and(
                                                                        Tables.FW_NODE_RELATION
                                                                                .VALID_FROM.le(now))
                                                                .and(
                                                                        Tables.FW_NODE_RELATION
                                                                                .VALID_UNTIL
                                                                                .isNull()
                                                                                .or(
                                                                                        Tables
                                                                                                .FW_NODE_RELATION
                                                                                                .VALID_UNTIL
                                                                                                .gt(
                                                                                                        now))))))
                        .fetchOne(0, Boolean.class));
    }

    public Optional<NodeRelationDtos.RelationView> findForUpdate(UUID id) {
        return Optional.ofNullable(
                        relationSelect()
                                .where(Tables.FW_NODE_RELATION.ID.eq(id))
                                .forUpdate()
                                .fetchOne())
                .map(this::map);
    }

    public List<ExistingRelation> findLiveBySourceNodeType(
            UUID sourceNodeTypeId, OffsetDateTime now) {
        var r = Tables.FW_NODE_RELATION.as("r");
        var targetNode = Tables.FW_NODE.as("target_node");
        var targetType = Tables.FW_NODE_TYPE.as("target_type");
        var rId = r.ID;
        var rSourceNodeId = r.SOURCE_NODE_ID;
        var rRelationType = r.RELATION_TYPE;
        var rTargetNodeId = r.TARGET_NODE_ID;
        var rDeclaredBy = r.DECLARED_BY_NODE_ID;
        var rStatus = r.STATUS;
        var rSourceTypeId = r.SOURCE_NODE_TYPE_ID;
        var rValidUntil = r.VALID_UNTIL;
        var rUniquenessKey = r.UNIQUENESS_KEY;
        var rAttributes = r.ATTRIBUTES;
        var targetNodeId = targetNode.ID;
        var targetNodeTypeId = targetNode.TYPE_ID;
        var targetTypeId = targetType.ID;
        var targetNamespace = targetType.NAMESPACE;
        var targetCode = targetType.CODE;
        Field<String> targetTypeIdentity =
                field("{0} || '/' || {1}", String.class, targetNamespace, targetCode)
                        .as("target_type_identity");

        return dsl.select(
                        rId,
                        rSourceNodeId,
                        rRelationType,
                        rTargetNodeId,
                        rDeclaredBy,
                        rStatus,
                        targetTypeIdentity,
                        rUniquenessKey,
                        rAttributes)
                .from(r)
                .leftJoin(targetNode)
                .on(targetNodeId.eq(rTargetNodeId))
                .leftJoin(targetType)
                .on(targetTypeId.eq(targetNodeTypeId))
                .where(
                        rSourceTypeId
                                .eq(sourceNodeTypeId)
                                .and(rStatus.in(NodeRelationStatus.liveCodes()))
                                .and(rValidUntil.isNull().or(rValidUntil.gt(now))))
                .orderBy(rRelationType, rId)
                .fetch()
                .map(
                        row ->
                                new ExistingRelation(
                                        row.get(rId),
                                        row.get(rSourceNodeId),
                                        row.get(rRelationType),
                                        row.get(rTargetNodeId),
                                        row.get(rDeclaredBy),
                                        row.get(rStatus),
                                        row.get(targetTypeIdentity),
                                        json(row.get(rUniquenessKey)),
                                        json(row.get(rAttributes))));
    }

    public boolean hasCardinalityViolation(
            UUID sourceNodeTypeId, String relationType, String cardinality, OffsetDateTime now) {
        return switch (cardinality) {
            case CARDINALITY_ONE_TO_ONE ->
                    hasGroupedDuplicate(
                                    sourceNodeTypeId,
                                    relationType,
                                    Tables.FW_NODE_RELATION.SOURCE_NODE_ID,
                                    now)
                            || hasGroupedDuplicate(
                                    sourceNodeTypeId,
                                    relationType,
                                    Tables.FW_NODE_RELATION.TARGET_NODE_ID,
                                    now);
            case CARDINALITY_ONE_TO_MANY ->
                    hasGroupedDuplicate(
                            sourceNodeTypeId,
                            relationType,
                            Tables.FW_NODE_RELATION.TARGET_NODE_ID,
                            now);
            case CARDINALITY_MANY_TO_ONE ->
                    hasGroupedDuplicate(
                            sourceNodeTypeId,
                            relationType,
                            Tables.FW_NODE_RELATION.SOURCE_NODE_ID,
                            now);
            case CARDINALITY_MANY_TO_MANY -> false;
            default ->
                    throw new IllegalArgumentException(
                            "Unsupported relation cardinality: " + cardinality);
        };
    }

    private boolean hasGroupedDuplicate(
            UUID sourceNodeTypeId,
            String relationType,
            Field<UUID> groupColumn,
            OffsetDateTime now) {
        return dsl.fetchExists(
                select(groupColumn)
                        .from(Tables.FW_NODE_RELATION)
                        .where(
                                Tables.FW_NODE_RELATION
                                        .SOURCE_NODE_TYPE_ID
                                        .eq(sourceNodeTypeId)
                                        .and(Tables.FW_NODE_RELATION.RELATION_TYPE.eq(relationType))
                                        .and(
                                                Tables.FW_NODE_RELATION.STATUS.in(
                                                        NodeRelationStatus.liveCodes()))
                                        .and(
                                                Tables.FW_NODE_RELATION
                                                        .VALID_UNTIL
                                                        .isNull()
                                                        .or(
                                                                Tables.FW_NODE_RELATION.VALID_UNTIL
                                                                        .gt(now))))
                        .groupBy(groupColumn)
                        .having(count().gt(inline(1)))
                        .limit(1));
    }

    public int rewriteUniquenessKeys(
            UUID sourceNodeTypeId, String relationType, String mode, OffsetDateTime now) {
        Field<JSONB> base =
                field(
                        "jsonb_build_object('mode', {0}, 'sourceNodeTypeId', {1}::text, 'relationType', {2}, 'sourceNodeId', {3}::text)",
                        JSONB.class,
                        val(mode),
                        Tables.FW_NODE_RELATION.SOURCE_NODE_TYPE_ID,
                        Tables.FW_NODE_RELATION.RELATION_TYPE,
                        Tables.FW_NODE_RELATION.SOURCE_NODE_ID);
        Field<JSONB> withTarget =
                field(
                        "CASE WHEN {0} <> {1} THEN jsonb_build_object('targetNodeId', {2}::text) ELSE '{}'::jsonb END",
                        JSONB.class,
                        val(mode),
                        inline(UNIQUENESS_PER_SOURCE),
                        Tables.FW_NODE_RELATION.TARGET_NODE_ID);
        Field<JSONB> withDeclarer =
                field(
                        "CASE WHEN {0} = {1} THEN jsonb_build_object('declaredByNodeId', {2}::text) ELSE '{}'::jsonb END",
                        JSONB.class,
                        val(mode),
                        inline(UNIQUENESS_PER_DECLARER),
                        Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID);
        Field<JSONB> withAction =
                field(
                        "CASE WHEN {0} IN ({1},{2},{3}) AND jsonb_typeof({4}->'actionId') = 'string' "
                                + "THEN jsonb_build_object('actionId', {4}->>'actionId') ELSE '{}'::jsonb END",
                        JSONB.class,
                        Tables.FW_NODE_RELATION.RELATION_TYPE,
                        inline(AUTH_GRANTS_ACTION),
                        inline(NodeCodes.APP_GRANTS_ACTION),
                        inline(NodeCodes.APP_REQUESTS_ACTION),
                        Tables.FW_NODE_RELATION.ATTRIBUTES);
        Field<JSONB> nextKey =
                field(
                        "{0} || {1} || {2} || {3}",
                        JSONB.class, base, withTarget, withDeclarer, withAction);
        return dsl.update(Tables.FW_NODE_RELATION)
                .set(Tables.FW_NODE_RELATION.UNIQUENESS_KEY, nextKey)
                .set(Tables.FW_NODE_RELATION.REVISION, Tables.FW_NODE_RELATION.REVISION.plus(1))
                .set(Tables.FW_NODE_RELATION.UPDATED_AT, now)
                .where(
                        Tables.FW_NODE_RELATION
                                .SOURCE_NODE_TYPE_ID
                                .eq(sourceNodeTypeId)
                                .and(Tables.FW_NODE_RELATION.RELATION_TYPE.eq(relationType))
                                .and(
                                        Tables.FW_NODE_RELATION.STATUS.in(
                                                NodeRelationStatus.liveCodes()))
                                .and(
                                        Tables.FW_NODE_RELATION
                                                .VALID_UNTIL
                                                .isNull()
                                                .or(Tables.FW_NODE_RELATION.VALID_UNTIL.gt(now))))
                .execute();
    }

    public boolean hasUniquenessViolation(
            UUID sourceNodeTypeId, String relationType, String mode, OffsetDateTime now) {
        Condition live =
                Tables.FW_NODE_RELATION
                        .SOURCE_NODE_TYPE_ID
                        .eq(sourceNodeTypeId)
                        .and(Tables.FW_NODE_RELATION.RELATION_TYPE.eq(relationType))
                        .and(Tables.FW_NODE_RELATION.STATUS.in(NodeRelationStatus.liveCodes()))
                        .and(
                                Tables.FW_NODE_RELATION
                                        .VALID_UNTIL
                                        .isNull()
                                        .or(Tables.FW_NODE_RELATION.VALID_UNTIL.gt(now)));

        Field<String> actionIdentity =
                NodeCodes.isActionScopedRelation(relationType)
                        ? field(
                                "CASE WHEN jsonb_typeof({0}->'actionId') = 'string' THEN {0}->>'actionId' END",
                                String.class, Tables.FW_NODE_RELATION.ATTRIBUTES)
                        : null;

        List<Field<?>> groupFields =
                switch (mode) {
                    case UNIQUENESS_GLOBAL ->
                            listOf(
                                    Tables.FW_NODE_RELATION.SOURCE_NODE_ID,
                                    Tables.FW_NODE_RELATION.TARGET_NODE_ID,
                                    actionIdentity);
                    case UNIQUENESS_PER_SOURCE ->
                            listOf(Tables.FW_NODE_RELATION.SOURCE_NODE_ID, actionIdentity);
                    case UNIQUENESS_PER_DECLARER ->
                            listOf(
                                    Tables.FW_NODE_RELATION.SOURCE_NODE_ID,
                                    Tables.FW_NODE_RELATION.TARGET_NODE_ID,
                                    Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID,
                                    actionIdentity);
                    default ->
                            throw new IllegalArgumentException(
                                    "Unsupported relation uniqueness: " + mode);
                };

        return dsl.fetchExists(
                select(groupFields.get(0))
                        .from(Tables.FW_NODE_RELATION)
                        .where(live)
                        .groupBy(groupFields.toArray(Field[]::new))
                        .having(count().gt(inline(1)))
                        .limit(1));
    }

    private static List<Field<?>> listOf(Field<?>... fields) {
        return java.util.Arrays.stream(fields).filter(f -> f != null).toList();
    }

    public boolean hasCycle(UUID sourceNodeTypeId, String relationType, OffsetDateTime now) {
        var edges =
                name("edges")
                        .as(
                                select(
                                                Tables.FW_NODE_RELATION.SOURCE_NODE_ID.as(
                                                        "source_id"),
                                                Tables.FW_NODE_RELATION.TARGET_NODE_ID.as(
                                                        "target_id"))
                                        .from(Tables.FW_NODE_RELATION)
                                        .where(
                                                Tables.FW_NODE_RELATION
                                                        .SOURCE_NODE_TYPE_ID
                                                        .eq(sourceNodeTypeId)
                                                        .and(
                                                                Tables.FW_NODE_RELATION
                                                                        .RELATION_TYPE.eq(
                                                                        relationType))
                                                        .and(
                                                                Tables.FW_NODE_RELATION.STATUS.in(
                                                                        NodeRelationStatus
                                                                                .liveCodes()))
                                                        .and(
                                                                Tables.FW_NODE_RELATION
                                                                        .VALID_UNTIL
                                                                        .isNull()
                                                                        .or(
                                                                                Tables
                                                                                        .FW_NODE_RELATION
                                                                                        .VALID_UNTIL
                                                                                        .gt(
                                                                                                now)))));
        Field<UUID> edgeSource = field(name("edges", "source_id"), UUID.class);
        Field<UUID> edgeTarget = field(name("edges", "target_id"), UUID.class);
        Field<UUID> reachStart = field(name("reach", "start_id"), UUID.class);
        Field<UUID> reachNode = field(name("reach", "node_id"), UUID.class);
        var reach =
                name("reach")
                        .as(
                                select(edgeSource.as("start_id"), edgeTarget.as("node_id"))
                                        .from(edges)
                                        .union(
                                                select(reachStart, edgeTarget)
                                                        .from(name("reach"))
                                                        .join(edges)
                                                        .on(edgeSource.eq(reachNode))));
        return dsl.withRecursive(edges, reach)
                        .selectOne()
                        .from(reach)
                        .where(reachStart.eq(reachNode))
                        .limit(1)
                        .fetchOne()
                != null;
    }

    public record ExpiredRelation(UUID id, UUID declaredByNodeId) {}

    public record ExistingRelation(
            UUID id,
            UUID sourceNodeId,
            String relationType,
            UUID targetNodeId,
            UUID declaredByNodeId,
            String status,
            String targetTypeIdentity,
            JsonNode uniquenessKey,
            JsonNode attributes) {}

    public void acquireInvariantLocks(List<String> lockKeys) {
        lockKeys.stream()
                .distinct()
                .sorted()
                .forEach(
                        lockKey ->
                                dsl.select(
                                                function(
                                                        "pg_advisory_xact_lock",
                                                        Object.class,
                                                        function(
                                                                "hashtextextended",
                                                                Long.class,
                                                                val(lockKey),
                                                                inline(0L))))
                                        .fetchOne());
    }

    public boolean hasLiveKey(String key, UUID excludingId, OffsetDateTime now) {
        Condition excluding =
                excludingId == null ? noCondition() : Tables.FW_NODE_RELATION.ID.ne(excludingId);
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE_RELATION)
                        .where(
                                Tables.FW_NODE_RELATION
                                        .UNIQUENESS_KEY
                                        .eq(JSONB.valueOf(key))
                                        .and(
                                                Tables.FW_NODE_RELATION.STATUS.in(
                                                        NodeRelationStatus.liveCodes()))
                                        .and(
                                                Tables.FW_NODE_RELATION
                                                        .VALID_UNTIL
                                                        .isNull()
                                                        .or(
                                                                Tables.FW_NODE_RELATION.VALID_UNTIL
                                                                        .gt(now)))
                                        .and(excluding)));
    }

    public boolean hasCardinalityConflict(
            UUID sourceNodeTypeId,
            String relationType,
            UUID sourceId,
            UUID targetId,
            String cardinality,
            UUID excludingId,
            OffsetDateTime now) {
        Condition excluding =
                excludingId == null ? noCondition() : Tables.FW_NODE_RELATION.ID.ne(excludingId);
        Condition live =
                Tables.FW_NODE_RELATION
                        .SOURCE_NODE_TYPE_ID
                        .eq(sourceNodeTypeId)
                        .and(Tables.FW_NODE_RELATION.RELATION_TYPE.eq(relationType))
                        .and(Tables.FW_NODE_RELATION.STATUS.in(NodeRelationStatus.liveCodes()))
                        .and(
                                Tables.FW_NODE_RELATION
                                        .VALID_UNTIL
                                        .isNull()
                                        .or(Tables.FW_NODE_RELATION.VALID_UNTIL.gt(now)))
                        .and(excluding);

        Condition endpoint =
                switch (cardinality) {
                    case CARDINALITY_ONE_TO_ONE ->
                            Tables.FW_NODE_RELATION
                                    .SOURCE_NODE_ID
                                    .eq(sourceId)
                                    .or(Tables.FW_NODE_RELATION.TARGET_NODE_ID.eq(targetId));
                    case CARDINALITY_ONE_TO_MANY ->
                            Tables.FW_NODE_RELATION.TARGET_NODE_ID.eq(targetId);
                    case CARDINALITY_MANY_TO_ONE ->
                            Tables.FW_NODE_RELATION.SOURCE_NODE_ID.eq(sourceId);
                    case CARDINALITY_MANY_TO_MANY -> null;
                    default ->
                            throw new IllegalArgumentException(
                                    "Unsupported relation cardinality: " + cardinality);
                };
        if (endpoint == null) return false;
        return dsl.fetchExists(selectOne().from(Tables.FW_NODE_RELATION).where(live.and(endpoint)));
    }

    public boolean createsCycle(
            UUID sourceNodeTypeId,
            UUID sourceId,
            UUID targetId,
            String relationType,
            OffsetDateTime now) {
        Field<UUID> reachableNode = field(name("reachable", "node_id"), UUID.class);
        var reachable =
                name("reachable")
                        .as(
                                select(val(targetId).as("node_id"))
                                        .union(
                                                select(Tables.FW_NODE_RELATION.TARGET_NODE_ID)
                                                        .from(Tables.FW_NODE_RELATION)
                                                        .join(
                                                                org.jooq
                                                                        .impl
                                                                        .DSL
                                                                        .table(name("reachable"))
                                                                        .as("p"))
                                                        .on(
                                                                Tables.FW_NODE_RELATION
                                                                        .SOURCE_NODE_ID.eq(
                                                                        field(
                                                                                name(
                                                                                        "p",
                                                                                        "node_id"),
                                                                                UUID.class)))
                                                        .where(
                                                                Tables.FW_NODE_RELATION
                                                                        .SOURCE_NODE_TYPE_ID
                                                                        .eq(sourceNodeTypeId)
                                                                        .and(
                                                                                Tables
                                                                                        .FW_NODE_RELATION
                                                                                        .RELATION_TYPE
                                                                                        .eq(
                                                                                                relationType))
                                                                        .and(
                                                                                Tables
                                                                                        .FW_NODE_RELATION
                                                                                        .STATUS.eq(
                                                                                        NodeRelationStatus
                                                                                                .ACTIVE
                                                                                                .code()))
                                                                        .and(
                                                                                Tables
                                                                                        .FW_NODE_RELATION
                                                                                        .VALID_FROM
                                                                                        .le(now))
                                                                        .and(
                                                                                Tables
                                                                                        .FW_NODE_RELATION
                                                                                        .VALID_UNTIL
                                                                                        .isNull()
                                                                                        .or(
                                                                                                Tables
                                                                                                        .FW_NODE_RELATION
                                                                                                        .VALID_UNTIL
                                                                                                        .gt(
                                                                                                                now))))));
        return dsl.withRecursive(reachable)
                        .select(reachableNode)
                        .from(reachable)
                        .where(reachableNode.eq(sourceId))
                        .fetchOne()
                != null;
    }

    public int updateValidity(
            UUID id, OffsetDateTime validUntil, long expectedRevision, OffsetDateTime now) {
        return dsl.update(Tables.FW_NODE_RELATION)
                .set(Tables.FW_NODE_RELATION.VALID_UNTIL, validUntil)
                .set(Tables.FW_NODE_RELATION.REVISION, Tables.FW_NODE_RELATION.REVISION.plus(1))
                .set(Tables.FW_NODE_RELATION.UPDATED_AT, now)
                .where(
                        Tables.FW_NODE_RELATION
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE_RELATION.REVISION.eq(expectedRevision))
                                .and(
                                        Tables.FW_NODE_RELATION.STATUS.in(
                                                NodeRelationStatus.liveCodes())))
                .execute();
    }

    public int transition(
            UUID id,
            String fromStatus,
            String toStatus,
            long expectedRevision,
            OffsetDateTime now) {
        return dsl.update(Tables.FW_NODE_RELATION)
                .set(Tables.FW_NODE_RELATION.STATUS, toStatus)
                .set(Tables.FW_NODE_RELATION.REVISION, Tables.FW_NODE_RELATION.REVISION.plus(1))
                .set(Tables.FW_NODE_RELATION.UPDATED_AT, now)
                .where(
                        Tables.FW_NODE_RELATION
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE_RELATION.STATUS.eq(fromStatus))
                                .and(Tables.FW_NODE_RELATION.REVISION.eq(expectedRevision)))
                .execute();
    }

    public NodeRelationDtos.PageView list(
            UUID sourceId, UUID targetId, String relationType, String status, int page, int size) {
        Condition condition = noCondition();
        if (sourceId != null)
            condition = condition.and(Tables.FW_NODE_RELATION.SOURCE_NODE_ID.eq(sourceId));
        if (targetId != null)
            condition = condition.and(Tables.FW_NODE_RELATION.TARGET_NODE_ID.eq(targetId));
        if (relationType != null && !relationType.isBlank())
            condition = condition.and(Tables.FW_NODE_RELATION.RELATION_TYPE.eq(relationType));
        if (status != null && !status.isBlank())
            condition = condition.and(Tables.FW_NODE_RELATION.STATUS.eq(status));
        long total = dsl.fetchCount(dsl.selectFrom(Tables.FW_NODE_RELATION).where(condition));
        List<NodeRelationDtos.RelationView> items =
                relationSelect()
                        .where(condition)
                        .orderBy(
                                Tables.FW_NODE_RELATION.CREATED_AT.desc(),
                                Tables.FW_NODE_RELATION.ID.asc())
                        .limit(size)
                        .offset((long) page * size)
                        .fetch()
                        .map(this::map);
        return new NodeRelationDtos.PageView(items, page, size, total);
    }

    /** ACTIVE App-owned action requests for {@code appNodeId} with no review row (ADR-0113). */
    public NodeRelationDtos.PageView listPendingAppActionRequests(
            UUID appNodeId, int page, int size) {
        Condition condition =
                Tables.FW_NODE_RELATION
                        .SOURCE_NODE_ID
                        .eq(appNodeId)
                        .and(Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID.eq(appNodeId))
                        .and(
                                Tables.FW_NODE_RELATION.RELATION_TYPE.eq(
                                        NodeCodes.APP_REQUESTS_ACTION))
                        .and(Tables.FW_NODE_RELATION.STATUS.eq(NodeRelationStatus.ACTIVE.code()))
                        .and(
                                Tables.FW_NODE_RELATION.SOURCE_NODE_TYPE_ID.eq(
                                        PlatformBootstrap.APP_TYPE_ID))
                        .and(
                                org.jooq.impl.DSL.notExists(
                                        selectOne()
                                                .from(Tables.FW_APP_ACTION_REQUEST_REVIEW)
                                                .where(
                                                        Tables.FW_APP_ACTION_REQUEST_REVIEW
                                                                .REQUEST_RELATION_ID.eq(
                                                                Tables.FW_NODE_RELATION.ID))));
        long total = dsl.fetchCount(dsl.selectFrom(Tables.FW_NODE_RELATION).where(condition));
        List<NodeRelationDtos.RelationView> items =
                relationSelect()
                        .where(condition)
                        .orderBy(
                                Tables.FW_NODE_RELATION.CREATED_AT.desc(),
                                Tables.FW_NODE_RELATION.ID.asc())
                        .limit(size)
                        .offset((long) page * size)
                        .fetch()
                        .map(this::map);
        return new NodeRelationDtos.PageView(items, page, size, total);
    }

    @SuppressWarnings("unchecked")
    private org.jooq.SelectJoinStep<Record> relationSelect() {
        return (org.jooq.SelectJoinStep<Record>)
                (org.jooq.SelectJoinStep<?>)
                        dsl.select(
                                        Tables.FW_NODE_RELATION.ID,
                                        Tables.FW_NODE_RELATION.SOURCE_NODE_ID,
                                        Tables.FW_NODE_RELATION.RELATION_TYPE,
                                        Tables.FW_NODE_RELATION.TARGET_NODE_ID,
                                        Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID,
                                        Tables.FW_NODE_RELATION.STATUS,
                                        Tables.FW_NODE_RELATION.UNIQUENESS_KEY,
                                        Tables.FW_NODE_RELATION.ATTRIBUTES,
                                        Tables.FW_NODE_RELATION.VALID_FROM,
                                        Tables.FW_NODE_RELATION.VALID_UNTIL,
                                        Tables.FW_NODE_RELATION.REVISION,
                                        Tables.FW_NODE_RELATION.CREATED_AT,
                                        Tables.FW_NODE_RELATION.UPDATED_AT)
                                .from(Tables.FW_NODE_RELATION);
    }

    private NodeRelationDtos.RelationView map(Record r) {
        return new NodeRelationDtos.RelationView(
                r.get(Tables.FW_NODE_RELATION.ID),
                r.get(Tables.FW_NODE_RELATION.SOURCE_NODE_ID),
                r.get(Tables.FW_NODE_RELATION.RELATION_TYPE),
                r.get(Tables.FW_NODE_RELATION.TARGET_NODE_ID),
                r.get(Tables.FW_NODE_RELATION.DECLARED_BY_NODE_ID),
                r.get(Tables.FW_NODE_RELATION.STATUS),
                false,
                json(r.get(Tables.FW_NODE_RELATION.UNIQUENESS_KEY)),
                json(r.get(Tables.FW_NODE_RELATION.ATTRIBUTES)),
                r.get(Tables.FW_NODE_RELATION.VALID_FROM),
                r.get(Tables.FW_NODE_RELATION.VALID_UNTIL),
                r.get(Tables.FW_NODE_RELATION.REVISION),
                r.get(Tables.FW_NODE_RELATION.CREATED_AT),
                r.get(Tables.FW_NODE_RELATION.UPDATED_AT));
    }

    private JsonNode json(Object value) {
        try {
            return objectMapper.readTree(value.toString());
        } catch (Exception e) {
            throw new IllegalStateException("Invalid JSON stored on NodeRelation", e);
        }
    }
}
