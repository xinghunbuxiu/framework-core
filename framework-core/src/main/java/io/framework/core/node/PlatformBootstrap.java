package io.framework.core.node;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Component
public class PlatformBootstrap implements ApplicationRunner {
    public static final UUID PLATFORM_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    public static final UUID PLATFORM_NODE_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");
    public static final UUID APP_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000003");
    public static final UUID APP_INSTANCE_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000004");
    public static final UUID SERVICE_IDENTITY_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000005");
    public static final UUID HUMAN_IDENTITY_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000006");
    public static final UUID AUTH_ROLE_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000007");
    public static final UUID PLATFORM_ADMINISTRATOR_ROLE_ID =
        UUID.fromString("00000000-0000-4000-8000-000000000008");
    public static final UUID AUTH_TYPE_ID = UUID.fromString("00000000-0000-4000-8000-000000000009");
    public static final UUID AUTH_NODE_ID = UUID.fromString("00000000-0000-4000-8000-00000000000a");

    private final JdbcTemplate jdbc;
    private final NodeRelationService relations;
    private final ObjectMapper objectMapper;
    private final String bootstrapAdministratorHumanNodeId;

    public PlatformBootstrap(JdbcTemplate jdbc, NodeRelationService relations,
                             ObjectMapper objectMapper,
                             @Value("${framework.auth.bootstrap-administrator-human-node-id:}")
                             String bootstrapAdministratorHumanNodeId) {
        this.jdbc = jdbc;
        this.relations = relations;
        this.objectMapper = objectMapper;
        this.bootstrapAdministratorHumanNodeId = bootstrapAdministratorHumanNodeId;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) { initialize(); }

    @Transactional
    public void initialize() {
        jdbc.update("""
            INSERT INTO fw_node_type
              (id,namespace,code,name,registered_by_node_id,status,attributes_schema,
               relation_rules,lifecycle_rules,parent_rules,description)
            VALUES (?,'SYS','PLATFORM','Platform',?,'ACTIVE',
                    '{"type":"object","additionalProperties":false}'::jsonb,'{"schemaVersion":2,"outgoing":[]}'::jsonb,'{}'::jsonb,'{}'::jsonb,
                    'Framework platform root type')
            ON CONFLICT (id) DO NOTHING
            """, PLATFORM_TYPE_ID, PLATFORM_NODE_ID);

        jdbc.update("""
            INSERT INTO fw_node
              (id,type_id,name,status,owner_node_id,parent_node_id,description)
            VALUES (?,?,'Platform Root','ACTIVE',?,NULL,'Framework platform root node')
            ON CONFLICT (id) DO NOTHING
            """, PLATFORM_NODE_ID, PLATFORM_TYPE_ID, PLATFORM_NODE_ID);

        insertSystemType(APP_TYPE_ID, "APP", "Application", """
            {"schemaVersion":2,"outgoing":[
              {"type":"SYS.APP_SERVICE_IDENTITY","targetTypes":["SYS/SERVICE_IDENTITY"],
               "cardinality":"ONE_TO_ONE","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY"},
              {"type":"APP.REQUESTS_ACTION","targetTypes":[],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"SOURCE_OWNER",
               "attributesSchema":{"type":"object","properties":{
                 "actionId":{"type":"string","minLength":1},
                 "requestedScope":{"type":"object","description":"Legacy request metadata only; Auth does not evaluate this field."},
                 "manifestVersion":{"type":"string","minLength":1}},
                 "required":["actionId","manifestVersion"],
                 "additionalProperties":false}},
              {"type":"APP.GRANTS_ACTION","targetTypes":[],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
               "attributesSchema":{"type":"object","properties":{
                 "actionId":{"type":"string","minLength":1},
                 "approvedScope":{"type":"object","description":"Legacy metadata only; Auth does not evaluate this field."},
                 "requestRelationId":{"type":"string","minLength":1}},
                 "required":["actionId","requestRelationId"],
                 "additionalProperties":false}}
            ]}
            """, "Framework-managed application identity type");

        insertSystemType(APP_INSTANCE_TYPE_ID, "APP_INSTANCE", "Application Instance", """
            {"schemaVersion":2,"outgoing":[
              {"type":"SYS.INSTANCE_OF_APP","targetTypes":["SYS/APP"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"},
              {"type":"SYS.INSTANCE_USES_IDENTITY","targetTypes":["SYS/SERVICE_IDENTITY"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """, "Framework-managed application instance type");

        insertSystemType(SERVICE_IDENTITY_TYPE_ID, "SERVICE_IDENTITY", "Service Identity",
            "{\"schemaVersion\":2,\"outgoing\":[]}", "Framework-managed machine identity type");
        insertSystemType(HUMAN_IDENTITY_TYPE_ID, "HUMAN_IDENTITY", "Human Identity", """
            {"schemaVersion":2,"outgoing":[
              {"type":"AUTH.MEMBER_OF","targetTypes":["SYS/AUTH_ROLE"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """, "Framework-managed human identity type");
        insertSystemType(AUTH_TYPE_ID, "AUTH", "Framework Authorization", """
            {"schemaVersion":2,"outgoing":[]}
            """, "Framework-owned authorization administration Node type");
        insertSystemType(AUTH_ROLE_TYPE_ID, "AUTH_ROLE", "Authorization Role", """
            {"schemaVersion":2,"outgoing":[
              {"type":"AUTH.GRANTS_ACTION","targetTypes":[],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
               "attributesSchema":{"type":"object","properties":{
                 "actionId":{"type":"string","minLength":1},
                 "approvedScope":{"type":"object"},
                 "requestRelationId":{"type":"string","minLength":1}},
                 "required":["actionId"],
                 "additionalProperties":false}}
            ]}
            """, "Framework-managed authorization role type");

        jdbc.update("""
            INSERT INTO fw_node
              (id,type_id,name,status,owner_node_id,parent_node_id,description)
            VALUES (?,?,'Platform Administrator','ACTIVE',?,?,?)
            ON CONFLICT (id) DO NOTHING
            """, PLATFORM_ADMINISTRATOR_ROLE_ID, AUTH_ROLE_TYPE_ID,
            PLATFORM_NODE_ID, PLATFORM_NODE_ID,
            "Reserved platform role for Framework administration");

        jdbc.update("""
            INSERT INTO fw_node
              (id,type_id,name,status,owner_node_id,parent_node_id,description)
            VALUES (?,?,'Framework Authorization','ACTIVE',?,?,?)
            ON CONFLICT (id) DO NOTHING
            """, AUTH_NODE_ID, AUTH_TYPE_ID, PLATFORM_NODE_ID, PLATFORM_NODE_ID,
            "Framework-owned Auth administration entry Node");

        Integer authNodeCount = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node
            WHERE id=? AND type_id=? AND name='Framework Authorization'
              AND status='ACTIVE' AND owner_node_id=? AND parent_node_id=?
            """, Integer.class, AUTH_NODE_ID, AUTH_TYPE_ID, PLATFORM_NODE_ID, PLATFORM_NODE_ID);
        if (authNodeCount == null || authNodeCount != 1) {
            throw new IllegalStateException("Reserved Framework Authorization Node conflicts with existing identity");
        }

        Integer administratorRoleCount = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node
            WHERE id=? AND type_id=? AND name='Platform Administrator'
              AND status='ACTIVE' AND owner_node_id=? AND parent_node_id=?
            """, Integer.class, PLATFORM_ADMINISTRATOR_ROLE_ID, AUTH_ROLE_TYPE_ID,
            PLATFORM_NODE_ID, PLATFORM_NODE_ID);
        if (administratorRoleCount == null || administratorRoleCount != 1) {
            throw new IllegalStateException("Reserved Platform Administrator role conflicts with existing Node");
        }

        enrollInitialAdministratorIfConfigured();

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


    /**
     * One-time operator-controlled enrollment. Existing relation history is never
     * reactivated by restarting the application, even when this property remains set.
     */
    private void enrollInitialAdministratorIfConfigured() {
        if (bootstrapAdministratorHumanNodeId == null || bootstrapAdministratorHumanNodeId.isBlank()) return;
        final UUID humanNodeId;
        try {
            humanNodeId = UUID.fromString(bootstrapAdministratorHumanNodeId);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                "framework.auth.bootstrap-administrator-human-node-id must be a UUID", exception);
        }
        Integer humanCount = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node
            WHERE id=? AND type_id=? AND status='ACTIVE'
            """, Integer.class, humanNodeId, HUMAN_IDENTITY_TYPE_ID);
        if (humanCount == null || humanCount != 1)
            throw new IllegalStateException("Configured bootstrap administrator must be an active HUMAN Node");

        Integer existingHistory = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=?
              AND relation_type='AUTH.MEMBER_OF'
            """, Integer.class, humanNodeId, PLATFORM_ADMINISTRATOR_ROLE_ID);
        if (existingHistory != null && existingHistory > 0) return;

        try {
            relations.createHumanRoleMembership(new NodeRelationDtos.CreateRequest(
                humanNodeId, "AUTH.MEMBER_OF", PLATFORM_ADMINISTRATOR_ROLE_ID,
                PLATFORM_NODE_ID, null, null, objectMapper.createObjectNode()), humanNodeId);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Could not enroll configured initial Platform Administrator", exception);
        }
    }

    private void insertSystemType(UUID id, String code, String name, String relationRules, String description) {
        jdbc.update("""
            INSERT INTO fw_node_type
              (id,namespace,code,name,registered_by_node_id,status,attributes_schema,
               relation_rules,lifecycle_rules,parent_rules,description)
            VALUES (?,'SYS',?,?,?,'ACTIVE',
                    '{"type":"object","additionalProperties":false}'::jsonb,
                    ?::jsonb,'{}'::jsonb,'{}'::jsonb,?)
            ON CONFLICT (id) DO NOTHING
            """, id, code, name, PLATFORM_NODE_ID, relationRules, description);
        Integer count = jdbc.queryForObject("""
            SELECT count(*) FROM fw_node_type
            WHERE id=? AND namespace='SYS' AND code=? AND status='ACTIVE'
              AND registered_by_node_id=?
            """, Integer.class, id, code, PLATFORM_NODE_ID);
        if (count == null || count != 1) {
            throw new IllegalStateException("Existing system NodeType conflicts with reserved identity: SYS/" + code);
        }
    }
}