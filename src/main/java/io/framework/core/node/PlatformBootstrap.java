package io.framework.core.node;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Component
public class PlatformBootstrap implements ApplicationRunner {
    public static final UUID PLATFORM_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    public static final UUID PLATFORM_NODE_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");

    private final JdbcTemplate jdbc;

    public PlatformBootstrap(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        initialize();
    }

    @Transactional
    public void initialize() {
        jdbc.update("""
            INSERT INTO fw_node_type
              (id,namespace,code,name,registered_by_node_id,status,attributes_schema,
               relation_rules,lifecycle_rules,parent_rules,description)
            VALUES (?,'SYS','PLATFORM','Platform',?,'ACTIVE',
                    '{"type":"object","additionalProperties":false}'::jsonb,'{"outgoing":[]}'::jsonb,'{}'::jsonb,'{}'::jsonb,
                    'Framework platform root type')
            ON CONFLICT (id) DO NOTHING
            """, PLATFORM_TYPE_ID, PLATFORM_NODE_ID);

        jdbc.update("""
            INSERT INTO fw_node
              (id,type_id,name,status,owner_node_id,parent_node_id,description)
            VALUES (?,?,'Platform Root','ACTIVE',?,NULL,'Framework platform root node')
            ON CONFLICT (id) DO NOTHING
            """, PLATFORM_NODE_ID, PLATFORM_TYPE_ID, PLATFORM_NODE_ID);

        Integer typeCount = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node_type
            WHERE id=? AND namespace='SYS' AND code='PLATFORM' AND status='ACTIVE'
            """, Integer.class, PLATFORM_TYPE_ID);
        Integer nodeCount = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node
            WHERE id=? AND type_id=? AND status='ACTIVE'
              AND owner_node_id=? AND parent_node_id IS NULL
            """, Integer.class, PLATFORM_NODE_ID, PLATFORM_TYPE_ID, PLATFORM_NODE_ID);

        if (typeCount == null || typeCount != 1 || nodeCount == null || nodeCount != 1) {
            throw new IllegalStateException("Existing platform root records conflict with reserved platform identity");
        }
    }
}