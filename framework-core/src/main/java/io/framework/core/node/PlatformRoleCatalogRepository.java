package io.framework.core.node;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

import static io.framework.core.node.NodeTables.CATALOG_ROLE_KEY;
import static io.framework.core.node.NodeTables.CATALOG_ROLE_NODE_ID;
import static io.framework.core.node.NodeTables.CATALOG_VERSION;
import static io.framework.core.node.NodeTables.PLATFORM_ROLE_CATALOG;
import static org.jooq.impl.DSL.function;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

@Repository
public class PlatformRoleCatalogRepository {
    private final DSLContext dsl;

    public PlatformRoleCatalogRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void acquireCatalogLock() {
        dsl.select(function("pg_advisory_xact_lock", Object.class,
                function("hashtextextended", Long.class,
                    val("framework:platform-role-catalog"), inline(0L))))
            .fetchOne();
    }

    public Optional<Entry> findByKey(String roleKey) {
        return Optional.ofNullable(dsl.select(CATALOG_ROLE_KEY, CATALOG_ROLE_NODE_ID, CATALOG_VERSION)
            .from(PLATFORM_ROLE_CATALOG)
            .where(CATALOG_ROLE_KEY.eq(roleKey))
            .fetchOne())
            .map(this::map);
    }

    public Optional<Entry> findByNodeId(UUID roleNodeId) {
        return Optional.ofNullable(dsl.select(CATALOG_ROLE_KEY, CATALOG_ROLE_NODE_ID, CATALOG_VERSION)
            .from(PLATFORM_ROLE_CATALOG)
            .where(CATALOG_ROLE_NODE_ID.eq(roleNodeId))
            .fetchOne())
            .map(this::map);
    }

    public java.util.List<Entry> findAll() {
        return dsl.select(CATALOG_ROLE_KEY, CATALOG_ROLE_NODE_ID, CATALOG_VERSION)
            .from(PLATFORM_ROLE_CATALOG)
            .orderBy(CATALOG_ROLE_KEY)
            .fetch(this::map);
    }

    public boolean containsNode(UUID nodeId) {
        return dsl.fetchExists(selectOne().from(PLATFORM_ROLE_CATALOG)
            .where(CATALOG_ROLE_NODE_ID.eq(nodeId)));
    }

    public void insert(String roleKey, UUID roleNodeId, int catalogVersion) {
        dsl.insertInto(PLATFORM_ROLE_CATALOG)
            .columns(CATALOG_ROLE_KEY, CATALOG_ROLE_NODE_ID, CATALOG_VERSION)
            .values(roleKey, roleNodeId, catalogVersion)
            .execute();
    }

    private Entry map(Record row) {
        return new Entry(row.get(CATALOG_ROLE_KEY),
            row.get(CATALOG_ROLE_NODE_ID), row.get(CATALOG_VERSION));
    }

    public record Entry(String roleKey, UUID roleNodeId, int catalogVersion) {}
}
