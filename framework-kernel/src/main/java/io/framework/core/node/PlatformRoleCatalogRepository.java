package io.framework.core.node;

import static org.jooq.impl.DSL.function;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.selectOne;
import static org.jooq.impl.DSL.val;

import io.framework.core.jooq.Tables;
import java.util.Optional;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

@Repository
public class PlatformRoleCatalogRepository {
    private final DSLContext dsl;

    public PlatformRoleCatalogRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void acquireCatalogLock() {
        dsl.select(
                        function(
                                "pg_advisory_xact_lock",
                                Object.class,
                                function(
                                        "hashtextextended",
                                        Long.class,
                                        val("framework:platform-role-catalog"),
                                        inline(0L))))
                .fetchOne();
    }

    public Optional<Entry> findByKey(String roleKey) {
        return Optional.ofNullable(
                        dsl.select(
                                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_KEY,
                                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_NODE_ID,
                                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.CATALOG_VERSION)
                                .from(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY)
                                .where(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_KEY.eq(roleKey))
                                .fetchOne())
                .map(this::map);
    }

    public Optional<Entry> findByNodeId(UUID roleNodeId) {
        return Optional.ofNullable(
                        dsl.select(
                                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_KEY,
                                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_NODE_ID,
                                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.CATALOG_VERSION)
                                .from(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY)
                                .where(
                                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_NODE_ID.eq(
                                                roleNodeId))
                                .fetchOne())
                .map(this::map);
    }

    public java.util.List<Entry> findAll() {
        return dsl.select(
                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_KEY,
                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_NODE_ID,
                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.CATALOG_VERSION)
                .from(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY)
                .orderBy(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_KEY)
                .fetch(this::map);
    }

    public boolean containsNode(UUID nodeId) {
        return dsl.fetchExists(
                selectOne()
                        .from(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY)
                        .where(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_NODE_ID.eq(nodeId)));
    }

    public void insert(String roleKey, UUID roleNodeId, int catalogVersion) {
        dsl.insertInto(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY)
                .columns(
                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_KEY,
                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_NODE_ID,
                        Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.CATALOG_VERSION)
                .values(roleKey, roleNodeId, catalogVersion)
                .execute();
    }

    private Entry map(Record row) {
        return new Entry(
                row.get(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_KEY),
                row.get(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.ROLE_NODE_ID),
                row.get(Tables.FW_PLATFORM_ROLE_CATALOG_ENTRY.CATALOG_VERSION));
    }

    public record Entry(String roleKey, UUID roleNodeId, int catalogVersion) {}
}
