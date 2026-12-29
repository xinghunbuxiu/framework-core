package io.framework.core.node;

import static org.jooq.impl.DSL.condition;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.selectOne;

import io.framework.api.node.NodeStatus;
import io.framework.core.jooq.Tables;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
public class NodeRepository implements NodeAvailability {
    private final DSLContext dsl;

    public NodeRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public boolean activeTypeExists(UUID id) {
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE_TYPE)
                        .where(
                                Tables.FW_NODE_TYPE
                                        .ID
                                        .eq(id)
                                        .and(
                                                Tables.FW_NODE_TYPE.STATUS.eq(
                                                        NodeTypeStatus.ACTIVE.code()))));
    }

    @Override
    public boolean isActive(UUID id) {
        return dsl.fetchExists(
                dsl.select(Tables.FW_NODE.ID)
                        .from(Tables.FW_NODE)
                        .where(
                                Tables.FW_NODE
                                        .ID
                                        .eq(id)
                                        .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code())))
                        .forShare());
    }

    public boolean activeNodeExists(UUID id) {
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE)
                        .where(
                                Tables.FW_NODE
                                        .ID
                                        .eq(id)
                                        .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code()))));
    }

    public boolean identityExists(UUID id) {
        return dsl.fetchExists(selectOne().from(Tables.FW_NODE).where(Tables.FW_NODE.ID.eq(id)));
    }

    /** True when another Node already stores the same attributes.appCode (ADR-0161). */
    public boolean appCodeTaken(String appCode, UUID excludingNodeId) {
        if (appCode == null || appCode.isBlank()) return false;
        Condition condition =
                org.jooq.impl.DSL.condition(
                        "{0}->>'appCode' = {1}", Tables.FW_NODE_ATTR.ATTRIBUTES, appCode.trim());
        if (excludingNodeId != null)
            condition = condition.and(Tables.FW_NODE_ATTR.NODE_ID.ne(excludingNodeId));
        return dsl.fetchExists(selectOne().from(Tables.FW_NODE_ATTR).where(condition));
    }

    public Optional<NodeDtos.NodeView> findForUpdate(UUID id) {
        return Optional.ofNullable(
                        dsl.select(
                                        Tables.FW_NODE.ID,
                                        Tables.FW_NODE.TYPE_ID,
                                        Tables.FW_NODE.NAME,
                                        Tables.FW_NODE.STATUS,
                                        Tables.FW_NODE.OWNER_NODE_ID,
                                        Tables.FW_NODE.PARENT_NODE_ID,
                                        Tables.FW_NODE.DESCRIPTION,
                                        Tables.FW_NODE.REVISION,
                                        Tables.FW_NODE.CREATED_AT,
                                        Tables.FW_NODE.UPDATED_AT,
                                        Tables.FW_NODE.ARCHIVED_AT,
                                        Tables.FW_NODE.ARCHIVED_FROM_STATUS)
                                .from(Tables.FW_NODE)
                                .where(
                                        Tables.FW_NODE
                                                .ID
                                                .eq(id)
                                                .and(
                                                        Tables.FW_NODE.STATUS.ne(
                                                                NodeStatus.TOMBSTONED.code())))
                                .forUpdate()
                                .fetchOne())
                .map(this::map);
    }

    public boolean hasActiveDependents(UUID id) {
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE)
                        .where(
                                (Tables.FW_NODE
                                                .PARENT_NODE_ID
                                                .eq(id)
                                                .or(Tables.FW_NODE.OWNER_NODE_ID.eq(id)))
                                        .and(
                                                Tables.FW_NODE.STATUS.in(
                                                        NodeStatus.archivableDependentCodes()))));
    }

    public boolean hasLiveDependents(UUID id) {
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_NODE)
                        .where(
                                (Tables.FW_NODE
                                                .PARENT_NODE_ID
                                                .eq(id)
                                                .or(Tables.FW_NODE.OWNER_NODE_ID.eq(id)))
                                        .and(
                                                Tables.FW_NODE.STATUS.ne(
                                                        NodeStatus.TOMBSTONED.code()))));
    }

    public void insert(UUID id, NodeDtos.CreateRequest r, String attributes) {
        dsl.insertInto(Tables.FW_NODE)
                .columns(
                        Tables.FW_NODE.ID,
                        Tables.FW_NODE.TYPE_ID,
                        Tables.FW_NODE.NAME,
                        Tables.FW_NODE.STATUS,
                        Tables.FW_NODE.OWNER_NODE_ID,
                        Tables.FW_NODE.PARENT_NODE_ID,
                        Tables.FW_NODE.DESCRIPTION)
                .values(
                        id,
                        r.typeId(),
                        r.name().trim(),
                        NodeStatus.PENDING.code(),
                        r.ownerNodeId(),
                        r.parentNodeId(),
                        r.description())
                .execute();
        dsl.insertInto(Tables.FW_NODE_ATTR)
                .columns(Tables.FW_NODE_ATTR.NODE_ID, Tables.FW_NODE_ATTR.ATTRIBUTES)
                .values(id, JSONB.valueOf(attributes))
                .execute();
    }

    public Optional<NodeDtos.NodeView> findForShare(UUID id) {
        return Optional.ofNullable(
                        dsl.select(
                                        Tables.FW_NODE.ID,
                                        Tables.FW_NODE.TYPE_ID,
                                        Tables.FW_NODE.NAME,
                                        Tables.FW_NODE.STATUS,
                                        Tables.FW_NODE.OWNER_NODE_ID,
                                        Tables.FW_NODE.PARENT_NODE_ID,
                                        Tables.FW_NODE.DESCRIPTION,
                                        Tables.FW_NODE.REVISION,
                                        Tables.FW_NODE.CREATED_AT,
                                        Tables.FW_NODE.UPDATED_AT,
                                        Tables.FW_NODE.ARCHIVED_AT,
                                        Tables.FW_NODE.ARCHIVED_FROM_STATUS)
                                .from(Tables.FW_NODE)
                                .where(
                                        Tables.FW_NODE
                                                .ID
                                                .eq(id)
                                                .and(
                                                        Tables.FW_NODE.STATUS.ne(
                                                                NodeStatus.TOMBSTONED.code())))
                                .forShare()
                                .fetchOne())
                .map(this::map);
    }

    public Optional<NodeDtos.NodeView> find(UUID id) {
        return Optional.ofNullable(
                        dsl.select(
                                        Tables.FW_NODE.ID,
                                        Tables.FW_NODE.TYPE_ID,
                                        Tables.FW_NODE.NAME,
                                        Tables.FW_NODE.STATUS,
                                        Tables.FW_NODE.OWNER_NODE_ID,
                                        Tables.FW_NODE.PARENT_NODE_ID,
                                        Tables.FW_NODE.DESCRIPTION,
                                        Tables.FW_NODE.REVISION,
                                        Tables.FW_NODE.CREATED_AT,
                                        Tables.FW_NODE.UPDATED_AT,
                                        Tables.FW_NODE.ARCHIVED_AT,
                                        Tables.FW_NODE.ARCHIVED_FROM_STATUS)
                                .from(Tables.FW_NODE)
                                .where(
                                        Tables.FW_NODE
                                                .ID
                                                .eq(id)
                                                .and(
                                                        Tables.FW_NODE.STATUS.ne(
                                                                NodeStatus.TOMBSTONED.code())))
                                .fetchOne())
                .map(this::map);
    }

    public Set<UUID> activeNodeIds(Collection<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        return dsl
                .select(Tables.FW_NODE.ID)
                .from(Tables.FW_NODE)
                .where(
                        Tables.FW_NODE
                                .ID
                                .in(ids)
                                .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code())))
                .fetch(Tables.FW_NODE.ID)
                .stream()
                .collect(Collectors.toSet());
    }

    public int activatePending(UUID id, long expectedRevision) {
        return dsl.update(Tables.FW_NODE)
                .set(Tables.FW_NODE.STATUS, NodeStatus.ACTIVE.code())
                .set(Tables.FW_NODE.REVISION, Tables.FW_NODE.REVISION.plus(1))
                .set(Tables.FW_NODE.UPDATED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_NODE
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE.REVISION.eq(expectedRevision))
                                .and(Tables.FW_NODE.STATUS.eq(NodeStatus.PENDING.code())))
                .execute();
    }

    public int update(UUID id, NodeDtos.UpdateRequest r) {
        return dsl.update(Tables.FW_NODE)
                .set(Tables.FW_NODE.NAME, r.name().trim())
                .set(Tables.FW_NODE.DESCRIPTION, r.description())
                .set(Tables.FW_NODE.REVISION, Tables.FW_NODE.REVISION.plus(1))
                .set(Tables.FW_NODE.UPDATED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_NODE
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE.REVISION.eq(r.expectedRevision()))
                                .and(
                                        Tables.FW_NODE.STATUS.notIn(
                                                NodeStatus.immutableMutationCodes())))
                .execute();
    }

    public int archive(UUID id, long expectedRevision) {
        return dsl.update(Tables.FW_NODE)
                .set(Tables.FW_NODE.ARCHIVED_FROM_STATUS, Tables.FW_NODE.STATUS)
                .set(Tables.FW_NODE.STATUS, NodeStatus.ARCHIVED.code())
                .set(Tables.FW_NODE.ARCHIVED_AT, currentOffsetDateTime())
                .set(Tables.FW_NODE.REVISION, Tables.FW_NODE.REVISION.plus(1))
                .set(Tables.FW_NODE.UPDATED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_NODE
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE.REVISION.eq(expectedRevision))
                                .and(Tables.FW_NODE.STATUS.in(NodeStatus.archivableSourceCodes())))
                .execute();
    }

    public int tombstone(UUID id, long expectedRevision) {
        return dsl.update(Tables.FW_NODE)
                .set(Tables.FW_NODE.STATUS, NodeStatus.TOMBSTONED.code())
                .set(Tables.FW_NODE.DELETED_AT, currentOffsetDateTime())
                .set(Tables.FW_NODE.REVISION, Tables.FW_NODE.REVISION.plus(1))
                .set(Tables.FW_NODE.UPDATED_AT, currentOffsetDateTime())
                .where(
                        Tables.FW_NODE
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE.REVISION.eq(expectedRevision))
                                .and(
                                        Tables.FW_NODE.STATUS.notIn(
                                                NodeStatus.immutableMutationCodes())))
                .execute();
    }

    public NodeDtos.PageView list(UUID parentId, UUID typeId, String status, int page, int size) {
        Condition condition = Tables.FW_NODE.STATUS.ne(NodeStatus.TOMBSTONED.code());
        if (parentId != null) condition = condition.and(Tables.FW_NODE.PARENT_NODE_ID.eq(parentId));
        if (typeId != null) condition = condition.and(Tables.FW_NODE.TYPE_ID.eq(typeId));
        if (status != null && !status.isBlank())
            condition = condition.and(Tables.FW_NODE.STATUS.eq(status));
        long total = dsl.fetchCount(dsl.selectFrom(Tables.FW_NODE).where(condition));
        List<NodeDtos.NodeView> items =
                dsl.select(
                                Tables.FW_NODE.ID,
                                Tables.FW_NODE.TYPE_ID,
                                Tables.FW_NODE.NAME,
                                Tables.FW_NODE.STATUS,
                                Tables.FW_NODE.OWNER_NODE_ID,
                                Tables.FW_NODE.PARENT_NODE_ID,
                                Tables.FW_NODE.DESCRIPTION,
                                Tables.FW_NODE.REVISION,
                                Tables.FW_NODE.CREATED_AT,
                                Tables.FW_NODE.UPDATED_AT,
                                Tables.FW_NODE.ARCHIVED_AT,
                                Tables.FW_NODE.ARCHIVED_FROM_STATUS)
                        .from(Tables.FW_NODE)
                        .where(condition)
                        .orderBy(Tables.FW_NODE.CREATED_AT.asc(), Tables.FW_NODE.ID.asc())
                        .limit(size)
                        .offset((long) page * size)
                        .fetch()
                        .map(this::map);
        return new NodeDtos.PageView(items, page, size, total);
    }

    /** Studio 的业务 App 列表不混入 Framework 自带平台服务。 */
    public NodeDtos.PageView listBusinessApps(int page, int size) {
        var node = Tables.FW_NODE.as("business_app");
        var attributes = Tables.FW_NODE_ATTR.as("business_app_attributes");
        Condition businessOnly =
                node.TYPE_ID
                        .eq(PlatformBootstrap.APP_TYPE_ID)
                        .and(node.STATUS.ne(NodeStatus.TOMBSTONED.code()))
                        .and(
                                condition(
                                        "({0}->>{1}) IS NULL OR ({0}->>{1}) <> {2}",
                                        attributes.ATTRIBUTES,
                                        inline(AppAttributes.KIND),
                                        inline(AppKind.PLATFORM_SERVICE.code())));
        long total =
                dsl.fetchCount(
                        dsl.selectOne()
                                .from(node)
                                .join(attributes)
                                .on(attributes.NODE_ID.eq(node.ID))
                                .where(businessOnly));
        List<NodeDtos.NodeView> items =
                dsl.select(
                                node.ID,
                                node.TYPE_ID,
                                node.NAME,
                                node.STATUS,
                                node.OWNER_NODE_ID,
                                node.PARENT_NODE_ID,
                                node.DESCRIPTION,
                                node.REVISION,
                                node.CREATED_AT,
                                node.UPDATED_AT,
                                node.ARCHIVED_AT,
                                node.ARCHIVED_FROM_STATUS)
                        .from(node)
                        .join(attributes)
                        .on(attributes.NODE_ID.eq(node.ID))
                        .where(businessOnly)
                        .orderBy(node.CREATED_AT.asc(), node.ID.asc())
                        .limit(size)
                        .offset((long) page * size)
                        .fetch(
                                row ->
                                        new NodeDtos.NodeView(
                                                row.get(node.ID),
                                                row.get(node.TYPE_ID),
                                                row.get(node.NAME),
                                                row.get(node.STATUS),
                                                row.get(node.OWNER_NODE_ID),
                                                row.get(node.PARENT_NODE_ID),
                                                row.get(node.DESCRIPTION),
                                                row.get(node.REVISION),
                                                row.get(node.CREATED_AT),
                                                row.get(node.UPDATED_AT),
                                                row.get(node.ARCHIVED_AT),
                                                row.get(node.ARCHIVED_FROM_STATUS)));
        return new NodeDtos.PageView(items, page, size, total);
    }

    private NodeDtos.NodeView map(Record r) {
        return new NodeDtos.NodeView(
                r.get(Tables.FW_NODE.ID),
                r.get(Tables.FW_NODE.TYPE_ID),
                r.get(Tables.FW_NODE.NAME),
                r.get(Tables.FW_NODE.STATUS),
                r.get(Tables.FW_NODE.OWNER_NODE_ID),
                r.get(Tables.FW_NODE.PARENT_NODE_ID),
                r.get(Tables.FW_NODE.DESCRIPTION),
                r.get(Tables.FW_NODE.REVISION),
                r.get(Tables.FW_NODE.CREATED_AT),
                r.get(Tables.FW_NODE.UPDATED_AT),
                r.get(Tables.FW_NODE.ARCHIVED_AT),
                r.get(Tables.FW_NODE.ARCHIVED_FROM_STATUS));
    }
}
