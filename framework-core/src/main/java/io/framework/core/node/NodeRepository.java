package io.framework.core.node;

import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static io.framework.core.node.NodeTables.ATTR_ATTRIBUTES;
import static io.framework.core.node.NodeTables.ATTR_NODE_ID;
import static io.framework.core.node.NodeTables.NODE;
import static io.framework.core.node.NodeTables.NODE_ARCHIVED_AT;
import static io.framework.core.node.NodeTables.NODE_ARCHIVED_FROM_STATUS;
import static io.framework.core.node.NodeTables.NODE_ATTR;
import static io.framework.core.node.NodeTables.NODE_CREATED_AT;
import static io.framework.core.node.NodeTables.NODE_DELETED_AT;
import static io.framework.core.node.NodeTables.NODE_DESCRIPTION;
import static io.framework.core.node.NodeTables.NODE_ID;
import static io.framework.core.node.NodeTables.NODE_NAME;
import static io.framework.core.node.NodeTables.NODE_OWNER_NODE_ID;
import static io.framework.core.node.NodeTables.NODE_PARENT_NODE_ID;
import static io.framework.core.node.NodeTables.NODE_REVISION;
import static io.framework.core.node.NodeTables.NODE_STATUS;
import static io.framework.core.node.NodeTables.NODE_TYPE;
import static io.framework.core.node.NodeTables.NODE_TYPE_ID;
import static io.framework.core.node.NodeTables.NODE_UPDATED_AT;
import static io.framework.core.node.NodeTables.TYPE_ID;
import static io.framework.core.node.NodeTables.TYPE_STATUS;
import static org.jooq.impl.DSL.currentOffsetDateTime;
import static org.jooq.impl.DSL.selectOne;

@Repository
public class NodeRepository implements NodeAvailability {
    private final DSLContext dsl;

    public NodeRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public boolean activeTypeExists(UUID id) {
        return dsl.fetchExists(selectOne().from(NODE_TYPE)
            .where(TYPE_ID.eq(id).and(TYPE_STATUS.eq(NodeTypeStatus.ACTIVE.code()))));
    }

    @Override
    public boolean isActive(UUID id) {
        return dsl.fetchExists(dsl.select(NODE_ID).from(NODE)
            .where(NODE_ID.eq(id).and(NODE_STATUS.eq(NodeStatus.ACTIVE.code())))
            .forShare());
    }

    public boolean activeNodeExists(UUID id) {
        return dsl.fetchExists(selectOne().from(NODE)
            .where(NODE_ID.eq(id).and(NODE_STATUS.eq(NodeStatus.ACTIVE.code()))));
    }

    public boolean identityExists(UUID id) {
        return dsl.fetchExists(selectOne().from(NODE).where(NODE_ID.eq(id)));
    }

    public Optional<NodeDtos.NodeView> findForUpdate(UUID id) {
        return Optional.ofNullable(dsl.select(
                NODE_ID, NODE_TYPE_ID, NODE_NAME, NODE_STATUS, NODE_OWNER_NODE_ID, NODE_PARENT_NODE_ID,
                NODE_DESCRIPTION, NODE_REVISION, NODE_CREATED_AT, NODE_UPDATED_AT,
                NODE_ARCHIVED_AT, NODE_ARCHIVED_FROM_STATUS)
            .from(NODE)
            .where(NODE_ID.eq(id).and(NODE_STATUS.ne(NodeStatus.TOMBSTONED.code())))
            .forUpdate()
            .fetchOne())
            .map(this::map);
    }

    public boolean hasActiveDependents(UUID id) {
        return dsl.fetchExists(selectOne().from(NODE)
            .where((NODE_PARENT_NODE_ID.eq(id).or(NODE_OWNER_NODE_ID.eq(id)))
                .and(NODE_STATUS.in(NodeStatus.archivableDependentCodes()))));
    }

    public boolean hasLiveDependents(UUID id) {
        return dsl.fetchExists(selectOne().from(NODE)
            .where((NODE_PARENT_NODE_ID.eq(id).or(NODE_OWNER_NODE_ID.eq(id)))
                .and(NODE_STATUS.ne(NodeStatus.TOMBSTONED.code()))));
    }

    public void insert(UUID id, NodeDtos.CreateRequest r, String attributes) {
        dsl.insertInto(NODE)
            .columns(NODE_ID, NODE_TYPE_ID, NODE_NAME, NODE_STATUS, NODE_OWNER_NODE_ID,
                NODE_PARENT_NODE_ID, NODE_DESCRIPTION)
            .values(id, r.typeId(), r.name().trim(), NodeStatus.PENDING.code(),
                r.ownerNodeId(), r.parentNodeId(), r.description())
            .execute();
        dsl.insertInto(NODE_ATTR)
            .columns(ATTR_NODE_ID, ATTR_ATTRIBUTES)
            .values(id, JSONB.valueOf(attributes))
            .execute();
    }

    public Optional<NodeDtos.NodeView> findForShare(UUID id) {
        return Optional.ofNullable(dsl.select(
                NODE_ID, NODE_TYPE_ID, NODE_NAME, NODE_STATUS, NODE_OWNER_NODE_ID, NODE_PARENT_NODE_ID,
                NODE_DESCRIPTION, NODE_REVISION, NODE_CREATED_AT, NODE_UPDATED_AT,
                NODE_ARCHIVED_AT, NODE_ARCHIVED_FROM_STATUS)
            .from(NODE)
            .where(NODE_ID.eq(id).and(NODE_STATUS.ne(NodeStatus.TOMBSTONED.code())))
            .forShare()
            .fetchOne())
            .map(this::map);
    }

    public Optional<NodeDtos.NodeView> find(UUID id) {
        return Optional.ofNullable(dsl.select(
                NODE_ID, NODE_TYPE_ID, NODE_NAME, NODE_STATUS, NODE_OWNER_NODE_ID, NODE_PARENT_NODE_ID,
                NODE_DESCRIPTION, NODE_REVISION, NODE_CREATED_AT, NODE_UPDATED_AT,
                NODE_ARCHIVED_AT, NODE_ARCHIVED_FROM_STATUS)
            .from(NODE)
            .where(NODE_ID.eq(id).and(NODE_STATUS.ne(NodeStatus.TOMBSTONED.code())))
            .fetchOne())
            .map(this::map);
    }

    public Set<UUID> activeNodeIds(Collection<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        return dsl.select(NODE_ID).from(NODE)
            .where(NODE_ID.in(ids).and(NODE_STATUS.eq(NodeStatus.ACTIVE.code())))
            .fetch(NODE_ID).stream().collect(Collectors.toSet());
    }

    public int activatePending(UUID id, long expectedRevision) {
        return dsl.update(NODE)
            .set(NODE_STATUS, NodeStatus.ACTIVE.code())
            .set(NODE_REVISION, NODE_REVISION.plus(1))
            .set(NODE_UPDATED_AT, currentOffsetDateTime())
            .where(NODE_ID.eq(id)
                .and(NODE_REVISION.eq(expectedRevision))
                .and(NODE_STATUS.eq(NodeStatus.PENDING.code())))
            .execute();
    }

    public int update(UUID id, NodeDtos.UpdateRequest r) {
        return dsl.update(NODE)
            .set(NODE_NAME, r.name().trim())
            .set(NODE_DESCRIPTION, r.description())
            .set(NODE_REVISION, NODE_REVISION.plus(1))
            .set(NODE_UPDATED_AT, currentOffsetDateTime())
            .where(NODE_ID.eq(id)
                .and(NODE_REVISION.eq(r.expectedRevision()))
                .and(NODE_STATUS.notIn(NodeStatus.immutableMutationCodes())))
            .execute();
    }

    public int archive(UUID id, long expectedRevision) {
        return dsl.update(NODE)
            .set(NODE_ARCHIVED_FROM_STATUS, NODE_STATUS)
            .set(NODE_STATUS, NodeStatus.ARCHIVED.code())
            .set(NODE_ARCHIVED_AT, currentOffsetDateTime())
            .set(NODE_REVISION, NODE_REVISION.plus(1))
            .set(NODE_UPDATED_AT, currentOffsetDateTime())
            .where(NODE_ID.eq(id)
                .and(NODE_REVISION.eq(expectedRevision))
                .and(NODE_STATUS.in(NodeStatus.archivableSourceCodes())))
            .execute();
    }

    public int tombstone(UUID id, long expectedRevision) {
        return dsl.update(NODE)
            .set(NODE_STATUS, NodeStatus.TOMBSTONED.code())
            .set(NODE_DELETED_AT, currentOffsetDateTime())
            .set(NODE_REVISION, NODE_REVISION.plus(1))
            .set(NODE_UPDATED_AT, currentOffsetDateTime())
            .where(NODE_ID.eq(id)
                .and(NODE_REVISION.eq(expectedRevision))
                .and(NODE_STATUS.notIn(NodeStatus.immutableMutationCodes())))
            .execute();
    }

    public NodeDtos.PageView list(UUID parentId, UUID typeId, String status, int page, int size) {
        Condition condition = NODE_STATUS.ne(NodeStatus.TOMBSTONED.code());
        if (parentId != null) condition = condition.and(NODE_PARENT_NODE_ID.eq(parentId));
        if (typeId != null) condition = condition.and(NODE_TYPE_ID.eq(typeId));
        if (status != null && !status.isBlank()) condition = condition.and(NODE_STATUS.eq(status));
        long total = dsl.fetchCount(dsl.selectFrom(NODE).where(condition));
        List<NodeDtos.NodeView> items = dsl.select(
                NODE_ID, NODE_TYPE_ID, NODE_NAME, NODE_STATUS, NODE_OWNER_NODE_ID, NODE_PARENT_NODE_ID,
                NODE_DESCRIPTION, NODE_REVISION, NODE_CREATED_AT, NODE_UPDATED_AT,
                NODE_ARCHIVED_AT, NODE_ARCHIVED_FROM_STATUS)
            .from(NODE).where(condition)
            .orderBy(NODE_CREATED_AT.asc(), NODE_ID.asc())
            .limit(size).offset((long) page * size).fetch().map(this::map);
        return new NodeDtos.PageView(items, page, size, total);
    }

    private NodeDtos.NodeView map(Record r) {
        return new NodeDtos.NodeView(
            r.get(NODE_ID), r.get(NODE_TYPE_ID), r.get(NODE_NAME), r.get(NODE_STATUS),
            r.get(NODE_OWNER_NODE_ID), r.get(NODE_PARENT_NODE_ID), r.get(NODE_DESCRIPTION),
            r.get(NODE_REVISION), r.get(NODE_CREATED_AT), r.get(NODE_UPDATED_AT),
            r.get(NODE_ARCHIVED_AT), r.get(NODE_ARCHIVED_FROM_STATUS));
    }
}
