package io.framework.core.node;

import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class PlatformRoleCatalogRepository {
    private final DSLContext dsl;

    public PlatformRoleCatalogRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public void acquireCatalogLock() {
        dsl.fetch("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
            "framework:platform-role-catalog");
    }

    public Optional<Entry> findByKey(String roleKey) {
        return dsl.fetch("""
            SELECT role_key,role_node_id,catalog_version
            FROM fw_platform_role_catalog_entry WHERE role_key=?
            """, roleKey).stream().findFirst().map(this::map);
    }

    public Optional<Entry> findByNodeId(UUID roleNodeId) {
        return dsl.fetch("""
            SELECT role_key,role_node_id,catalog_version
            FROM fw_platform_role_catalog_entry WHERE role_node_id=?
            """, roleNodeId).stream().findFirst().map(this::map);
    }

    public java.util.List<Entry> findAll() {
        return dsl.fetch("""
            SELECT role_key,role_node_id,catalog_version
            FROM fw_platform_role_catalog_entry ORDER BY role_key
            """).map(this::map);
    }

    public boolean containsNode(UUID nodeId) {
        return !dsl.fetch("""
            SELECT 1 FROM fw_platform_role_catalog_entry WHERE role_node_id=?
            """, nodeId).isEmpty();
    }

    public void insert(String roleKey, UUID roleNodeId, int catalogVersion) {
        dsl.execute("""
            INSERT INTO fw_platform_role_catalog_entry(role_key,role_node_id,catalog_version)
            VALUES (?,?,?)
            """, roleKey, roleNodeId, catalogVersion);
    }

    private Entry map(Record row) {
        return new Entry(row.get("role_key", String.class),
            row.get("role_node_id", UUID.class), row.get("catalog_version", Integer.class));
    }

    public record Entry(String roleKey, UUID roleNodeId, int catalogVersion) {}
}
