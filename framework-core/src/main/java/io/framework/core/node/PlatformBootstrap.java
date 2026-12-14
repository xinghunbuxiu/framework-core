package io.framework.core.node;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

import static io.framework.core.node.NodeTables.NODE;
import static io.framework.core.node.NodeTables.NODE_DESCRIPTION;
import static io.framework.core.node.NodeTables.NODE_ID;
import static io.framework.core.node.NodeTables.NODE_NAME;
import static io.framework.core.node.NodeTables.NODE_OWNER_NODE_ID;
import static io.framework.core.node.NodeTables.NODE_PARENT_NODE_ID;
import static io.framework.core.node.NodeTables.NODE_STATUS;
import static io.framework.core.node.NodeTables.NODE_TYPE;
import static io.framework.core.node.NodeTables.NODE_TYPE_ID;
import static io.framework.core.node.NodeTables.RELATION;
import static io.framework.core.node.NodeTables.RELATION_SOURCE_NODE_ID;
import static io.framework.core.node.NodeTables.RELATION_TARGET_NODE_ID;
import static io.framework.core.node.NodeTables.RELATION_TYPE;
import static io.framework.core.node.NodeTables.TYPE_ATTRIBUTES_SCHEMA;
import static io.framework.core.node.NodeTables.TYPE_CODE;
import static io.framework.core.node.NodeTables.TYPE_DESCRIPTION;
import static io.framework.core.node.NodeTables.TYPE_ID;
import static io.framework.core.node.NodeTables.TYPE_LIFECYCLE_RULES;
import static io.framework.core.node.NodeTables.TYPE_NAME;
import static io.framework.core.node.NodeTables.TYPE_NAMESPACE;
import static io.framework.core.node.NodeTables.TYPE_PARENT_RULES;
import static io.framework.core.node.NodeTables.TYPE_REGISTERED_BY_NODE_ID;
import static io.framework.core.node.NodeTables.TYPE_RELATION_RULES;
import static io.framework.core.node.NodeTables.TYPE_STATUS;
import static org.jooq.impl.DSL.condition;
import static org.jooq.impl.DSL.val;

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

    private static final JSONB EMPTY_OBJECT_SCHEMA =
        JSONB.valueOf("{\"type\":\"object\",\"additionalProperties\":false}");
    private static final JSONB EMPTY_OBJECT = JSONB.valueOf("{}");
    private static final JSONB EMPTY_RELATION_RULES = JSONB.valueOf("{\"schemaVersion\":2,\"outgoing\":[]}");

    private static final String APP_SUSPENDED_RULE_FRAGMENT = """
        [{
          "type":"APP.SUSPENDED",
          "targetTypes":["SYS/PLATFORM"],
          "cardinality":"MANY_TO_ONE",
          "uniqueness":"PER_SOURCE",
          "allowSelf":false,
          "acyclic":false,
          "declarerPolicy":"PLATFORM_ONLY",
          "attributesSchema":{
            "type":"object",
            "properties":{"reason":{"type":"string","minLength":1,"maxLength":1000}},
            "required":["reason"],
            "additionalProperties":false
          }
        }]
        """;

    private final DSLContext dsl;
    private final NodeRelationService relations;
    private final ObjectMapper objectMapper;
    private final PlatformRoleCatalogRegistrar roleCatalog;
    private final String bootstrapAdministratorHumanNodeId;

    public PlatformBootstrap(DSLContext dsl, NodeRelationService relations,
                             ObjectMapper objectMapper, PlatformRoleCatalogRegistrar roleCatalog,
                             @Value("${framework.auth.bootstrap-administrator-human-node-id:}")
                             String bootstrapAdministratorHumanNodeId) {
        this.dsl = dsl;
        this.relations = relations;
        this.objectMapper = objectMapper;
        this.roleCatalog = roleCatalog;
        this.bootstrapAdministratorHumanNodeId = bootstrapAdministratorHumanNodeId;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) { initialize(); }

    @Transactional
    public void initialize() {
        dsl.insertInto(NODE_TYPE)
            .columns(TYPE_ID, TYPE_NAMESPACE, TYPE_CODE, TYPE_NAME, TYPE_REGISTERED_BY_NODE_ID,
                TYPE_STATUS, TYPE_ATTRIBUTES_SCHEMA, TYPE_RELATION_RULES,
                TYPE_LIFECYCLE_RULES, TYPE_PARENT_RULES, TYPE_DESCRIPTION)
            .values(PLATFORM_TYPE_ID, NodeCodes.NAMESPACE_SYS, NodeCodes.TYPE_PLATFORM, "Platform",
                PLATFORM_NODE_ID, NodeTypeStatus.ACTIVE.code(), EMPTY_OBJECT_SCHEMA,
                EMPTY_RELATION_RULES, EMPTY_OBJECT, EMPTY_OBJECT,
                "Framework platform root type")
            .onConflict(TYPE_ID)
            .doNothing()
            .execute();

        dsl.insertInto(NODE)
            .columns(NODE_ID, NODE_TYPE_ID, NODE_NAME, NODE_STATUS, NODE_OWNER_NODE_ID,
                NODE_PARENT_NODE_ID, NODE_DESCRIPTION)
            .values(PLATFORM_NODE_ID, PLATFORM_TYPE_ID, "Platform Root", NodeStatus.ACTIVE.code(),
                PLATFORM_NODE_ID, null, "Framework platform root node")
            .onConflict(NODE_ID)
            .doNothing()
            .execute();

        insertSystemType(APP_TYPE_ID, NodeCodes.TYPE_APP, "Application", """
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
                 "manifestVersion":{"type":"string","minLength":1},
                 "manifestHash":{"type":"string","pattern":"^[0-9a-f]{64}$"}},
                 "required":["actionId","manifestVersion","manifestHash"],
                 "additionalProperties":false}},
              {"type":"APP.GRANTS_ACTION","targetTypes":[],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
               "attributesSchema":{"type":"object","properties":{
                 "actionId":{"type":"string","minLength":1},
                 "approvedScope":{"type":"object","description":"Legacy metadata only; Auth does not evaluate this field."},
                 "requestRelationId":{"type":"string","minLength":1}},
                 "required":["actionId","requestRelationId"],
                 "additionalProperties":false}},
              {"type":"APP.SUSPENDED","targetTypes":["SYS/PLATFORM"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
               "attributesSchema":{"type":"object","properties":{
                 "reason":{"type":"string","minLength":1,"maxLength":1000}},
                 "required":["reason"],"additionalProperties":false}}
            ]}
            """, "Framework-managed application identity type");
        assertAppSuspensionRelationRule();

        insertSystemType(APP_INSTANCE_TYPE_ID, NodeCodes.TYPE_APP_INSTANCE, "Application Instance", """
            {"schemaVersion":2,"outgoing":[
              {"type":"SYS.INSTANCE_OF_APP","targetTypes":["SYS/APP"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"},
              {"type":"SYS.INSTANCE_USES_IDENTITY","targetTypes":["SYS/SERVICE_IDENTITY"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """, "Framework-managed application instance type");

        insertSystemType(SERVICE_IDENTITY_TYPE_ID, NodeCodes.TYPE_SERVICE_IDENTITY, "Service Identity",
            EMPTY_RELATION_RULES.data(), "Framework-managed machine identity type");
        insertSystemType(HUMAN_IDENTITY_TYPE_ID, NodeCodes.TYPE_HUMAN_IDENTITY, "Human Identity", """
            {"schemaVersion":2,"outgoing":[
              {"type":"AUTH.MEMBER_OF","targetTypes":["SYS/AUTH_ROLE"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """, "Framework-managed human identity type");
        insertSystemType(AUTH_TYPE_ID, NodeCodes.TYPE_AUTH, "Framework Authorization", """
            {"schemaVersion":2,"outgoing":[]}
            """, "Framework-owned authorization administration Node type");
        insertSystemType(AUTH_ROLE_TYPE_ID, NodeCodes.TYPE_AUTH_ROLE, "Authorization Role", """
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

        dsl.insertInto(NODE)
            .columns(NODE_ID, NODE_TYPE_ID, NODE_NAME, NODE_STATUS, NODE_OWNER_NODE_ID,
                NODE_PARENT_NODE_ID, NODE_DESCRIPTION)
            .values(AUTH_NODE_ID, AUTH_TYPE_ID, "Framework Authorization", NodeStatus.ACTIVE.code(),
                PLATFORM_NODE_ID, PLATFORM_NODE_ID,
                "Framework-owned Auth administration entry Node")
            .onConflict(NODE_ID)
            .doNothing()
            .execute();

        int authNodeCount = dsl.fetchCount(NODE,
            NODE_ID.eq(AUTH_NODE_ID)
                .and(NODE_TYPE_ID.eq(AUTH_TYPE_ID))
                .and(NODE_NAME.eq("Framework Authorization"))
                .and(NODE_STATUS.eq(NodeStatus.ACTIVE.code()))
                .and(NODE_OWNER_NODE_ID.eq(PLATFORM_NODE_ID))
                .and(NODE_PARENT_NODE_ID.eq(PLATFORM_NODE_ID)));
        if (authNodeCount != 1) {
            throw new IllegalStateException("Reserved Framework Authorization Node conflicts with existing identity");
        }

        roleCatalog.reconcile();
        for (String action : CoreNodeRegistrar.administrativeActionIds())
            relations.ensurePlatformAdministratorActionGrant(PLATFORM_NODE_ID, action);
        enrollInitialAdministratorIfConfigured();

        int typeCount = dsl.fetchCount(NODE_TYPE,
            TYPE_ID.eq(PLATFORM_TYPE_ID)
                .and(TYPE_NAMESPACE.eq(NodeCodes.NAMESPACE_SYS))
                .and(TYPE_CODE.eq(NodeCodes.TYPE_PLATFORM))
                .and(TYPE_STATUS.eq(NodeTypeStatus.ACTIVE.code())));
        int nodeCount = dsl.fetchCount(NODE,
            NODE_ID.eq(PLATFORM_NODE_ID)
                .and(NODE_TYPE_ID.eq(PLATFORM_TYPE_ID))
                .and(NODE_STATUS.eq(NodeStatus.ACTIVE.code()))
                .and(NODE_OWNER_NODE_ID.eq(PLATFORM_NODE_ID))
                .and(NODE_PARENT_NODE_ID.isNull()));
        if (typeCount != 1 || nodeCount != 1) {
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
        int humanCount = dsl.fetchCount(NODE,
            NODE_ID.eq(humanNodeId)
                .and(NODE_TYPE_ID.eq(HUMAN_IDENTITY_TYPE_ID))
                .and(NODE_STATUS.eq(NodeStatus.ACTIVE.code())));
        if (humanCount != 1)
            throw new IllegalStateException("Configured bootstrap administrator must be an active HUMAN Node");

        int existingHistory = dsl.fetchCount(RELATION,
            RELATION_SOURCE_NODE_ID.eq(humanNodeId)
                .and(RELATION_TARGET_NODE_ID.eq(PLATFORM_ADMINISTRATOR_ROLE_ID))
                .and(RELATION_TYPE.eq(NodeCodes.AUTH_MEMBER_OF)));
        if (existingHistory > 0) return;

        try {
            relations.createHumanRoleMembership(new NodeRelationDtos.CreateRequest(
                humanNodeId, NodeCodes.AUTH_MEMBER_OF, PLATFORM_ADMINISTRATOR_ROLE_ID,
                PLATFORM_NODE_ID, null, null, objectMapper.createObjectNode()), humanNodeId);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Could not enroll configured initial Platform Administrator", exception);
        }
    }

    private void assertAppSuspensionRelationRule() {
        int count = dsl.fetchCount(NODE_TYPE,
            TYPE_ID.eq(APP_TYPE_ID)
                .and(TYPE_NAMESPACE.eq(NodeCodes.NAMESPACE_SYS))
                .and(TYPE_CODE.eq(NodeCodes.TYPE_APP))
                .and(condition("{0}->'outgoing' @> {1}",
                    TYPE_RELATION_RULES, val(JSONB.valueOf(APP_SUSPENDED_RULE_FRAGMENT.trim())))));
        if (count != 1)
            throw new IllegalStateException("APP NodeType must declare the reserved APP.SUSPENDED relation rule");
    }

    private void insertSystemType(UUID id, String code, String name, String relationRules, String description) {
        dsl.insertInto(NODE_TYPE)
            .columns(TYPE_ID, TYPE_NAMESPACE, TYPE_CODE, TYPE_NAME, TYPE_REGISTERED_BY_NODE_ID,
                TYPE_STATUS, TYPE_ATTRIBUTES_SCHEMA, TYPE_RELATION_RULES,
                TYPE_LIFECYCLE_RULES, TYPE_PARENT_RULES, TYPE_DESCRIPTION)
            .values(id, NodeCodes.NAMESPACE_SYS, code, name, PLATFORM_NODE_ID,
                NodeTypeStatus.ACTIVE.code(), EMPTY_OBJECT_SCHEMA,
                JSONB.valueOf(relationRules), EMPTY_OBJECT, EMPTY_OBJECT, description)
            .onConflict(TYPE_ID)
            .doNothing()
            .execute();
        int count = dsl.fetchCount(NODE_TYPE,
            TYPE_ID.eq(id)
                .and(TYPE_NAMESPACE.eq(NodeCodes.NAMESPACE_SYS))
                .and(TYPE_CODE.eq(code))
                .and(TYPE_STATUS.eq(NodeTypeStatus.ACTIVE.code()))
                .and(TYPE_REGISTERED_BY_NODE_ID.eq(PLATFORM_NODE_ID)));
        if (count != 1) {
            throw new IllegalStateException("Existing system NodeType conflicts with reserved identity: SYS/" + code);
        }
    }
}
