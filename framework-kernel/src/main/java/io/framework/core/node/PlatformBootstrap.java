package io.framework.core.node;

import static org.jooq.impl.DSL.condition;
import static org.jooq.impl.DSL.val;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeStatus;
import io.framework.core.jooq.Tables;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Order(0)
public class PlatformBootstrap implements ApplicationRunner {
    public static final UUID PLATFORM_TYPE_ID =
            io.framework.api.node.PlatformNodes.PLATFORM_TYPE_ID;
    public static final UUID PLATFORM_NODE_ID =
            io.framework.api.node.PlatformNodes.PLATFORM_NODE_ID;
    public static final UUID APP_TYPE_ID = io.framework.api.node.PlatformNodes.APP_TYPE_ID;
    public static final UUID APP_INSTANCE_TYPE_ID =
            io.framework.api.node.PlatformNodes.APP_INSTANCE_TYPE_ID;
    public static final UUID SERVICE_IDENTITY_TYPE_ID =
            io.framework.api.node.PlatformNodes.SERVICE_IDENTITY_TYPE_ID;
    public static final UUID HUMAN_IDENTITY_TYPE_ID =
            io.framework.api.node.PlatformNodes.HUMAN_IDENTITY_TYPE_ID;
    public static final UUID AUTH_ROLE_TYPE_ID =
            io.framework.api.node.PlatformNodes.AUTH_ROLE_TYPE_ID;
    public static final UUID PLATFORM_ADMINISTRATOR_ROLE_ID =
            io.framework.api.node.PlatformNodes.PLATFORM_ADMINISTRATOR_ROLE_ID;
    public static final UUID AUTH_TYPE_ID = io.framework.api.node.PlatformNodes.AUTH_TYPE_ID;
    public static final UUID AUTH_NODE_ID = io.framework.api.node.PlatformNodes.AUTH_NODE_ID;
    public static final UUID PLUGIN_TYPE_ID = io.framework.api.node.PlatformNodes.PLUGIN_TYPE_ID;
    public static final UUID PLUGIN_NODE_ID = io.framework.api.node.PlatformNodes.PLUGIN_NODE_ID;
    public static final UUID SECRET_TYPE_ID = io.framework.api.node.PlatformNodes.SECRET_TYPE_ID;
    public static final UUID SECRET_NODE_ID = io.framework.api.node.PlatformNodes.SECRET_NODE_ID;

    private static final JSONB EMPTY_OBJECT_SCHEMA =
            JSONB.valueOf("{\"type\":\"object\",\"additionalProperties\":false}");

    /** SYS/APP Node attributes: stable appCode for CallerApp / storage tenancy (ADR-0161). */
    private static final JSONB APP_ATTRIBUTES_SCHEMA =
            JSONB.valueOf(
                    "{\"type\":\"object\",\"properties\":{\"appCode\":{\"type\":\"string\",\"minLength\":3,"
                            + "\"maxLength\":128,\"pattern\":\"^[a-z][a-z0-9]*([.][a-z0-9][a-z0-9_-]*)*$\"},"
                            + "\"kind\":{\"type\":\"string\",\"enum\":[\"BUSINESS\",\"PLATFORM_SERVICE\"]}},"
                            + "\"additionalProperties\":false}");

    private static final JSONB EMPTY_OBJECT = JSONB.valueOf("{}");
    private static final JSONB EMPTY_RELATION_RULES =
            JSONB.valueOf("{\"schemaVersion\":2,\"outgoing\":[]}");

    private static final String APP_SUSPENDED_RULE_FRAGMENT =
            """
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

    public PlatformBootstrap(
            DSLContext dsl,
            NodeRelationService relations,
            ObjectMapper objectMapper,
            PlatformRoleCatalogRegistrar roleCatalog,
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
    public void run(ApplicationArguments args) {
        initialize();
    }

    @Transactional
    public void initialize() {
        dsl.insertInto(Tables.FW_NODE_TYPE)
                .columns(
                        Tables.FW_NODE_TYPE.ID,
                        Tables.FW_NODE_TYPE.NAMESPACE,
                        Tables.FW_NODE_TYPE.CODE,
                        Tables.FW_NODE_TYPE.NAME,
                        Tables.FW_NODE_TYPE.REGISTERED_BY_NODE_ID,
                        Tables.FW_NODE_TYPE.STATUS,
                        Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA,
                        Tables.FW_NODE_TYPE.RELATION_RULES,
                        Tables.FW_NODE_TYPE.LIFECYCLE_RULES,
                        Tables.FW_NODE_TYPE.PARENT_RULES,
                        Tables.FW_NODE_TYPE.DESCRIPTION)
                .values(
                        PLATFORM_TYPE_ID,
                        NodeCodes.NAMESPACE_SYS,
                        NodeCodes.TYPE_PLATFORM,
                        "Platform",
                        PLATFORM_NODE_ID,
                        NodeTypeStatus.ACTIVE.code(),
                        EMPTY_OBJECT_SCHEMA,
                        EMPTY_RELATION_RULES,
                        EMPTY_OBJECT,
                        EMPTY_OBJECT,
                        "Framework platform root type")
                .onConflict(Tables.FW_NODE_TYPE.ID)
                .doNothing()
                .execute();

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
                        PLATFORM_NODE_ID,
                        PLATFORM_TYPE_ID,
                        "Platform Root",
                        NodeStatus.ACTIVE.code(),
                        PLATFORM_NODE_ID,
                        null,
                        "Framework platform root node")
                .onConflict(Tables.FW_NODE.ID)
                .doNothing()
                .execute();

        insertSystemType(
                APP_TYPE_ID,
                NodeCodes.TYPE_APP,
                "Application",
                APP_ATTRIBUTES_SCHEMA,
                """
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
            """,
                "Framework-managed application identity type");
        ensureAppAttributesSchema();
        assertAppSuspensionRelationRule();

        insertSystemType(
                APP_INSTANCE_TYPE_ID,
                NodeCodes.TYPE_APP_INSTANCE,
                "Application Instance",
                """
            {"schemaVersion":2,"outgoing":[
              {"type":"SYS.INSTANCE_OF_APP","targetTypes":["SYS/APP"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"},
              {"type":"SYS.INSTANCE_USES_IDENTITY","targetTypes":["SYS/SERVICE_IDENTITY"],
               "cardinality":"MANY_TO_ONE","uniqueness":"PER_SOURCE","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """,
                "Framework-managed application instance type");

        insertSystemType(
                SERVICE_IDENTITY_TYPE_ID,
                NodeCodes.TYPE_SERVICE_IDENTITY,
                "Service Identity",
                EMPTY_RELATION_RULES.data(),
                "Framework-managed machine identity type");
        insertSystemType(
                HUMAN_IDENTITY_TYPE_ID,
                NodeCodes.TYPE_HUMAN_IDENTITY,
                "Human Identity",
                """
            {"schemaVersion":2,"outgoing":[
              {"type":"AUTH.MEMBER_OF","targetTypes":["SYS/AUTH_ROLE"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL","allowSelf":false,
               "acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """,
                "Framework-managed human identity type");
        insertSystemType(
                AUTH_TYPE_ID,
                NodeCodes.TYPE_AUTH,
                "Framework Authorization",
                """
            {"schemaVersion":2,"outgoing":[]}
            """,
                "Framework-owned authorization administration Node type");
        insertSystemType(
                PLUGIN_TYPE_ID,
                NodeCodes.TYPE_PLUGIN,
                "Framework Plugin Administration",
                """
            {"schemaVersion":2,"outgoing":[]}
            """,
                "Framework-owned plugin administration Node type");
        insertSystemType(
                SECRET_TYPE_ID,
                NodeCodes.TYPE_SECRET,
                "Framework Secret Center",
                """
            {"schemaVersion":2,"outgoing":[]}
            """,
                "Framework-owned Secret Center administration Node type");
        insertSystemType(
                AUTH_ROLE_TYPE_ID,
                NodeCodes.TYPE_AUTH_ROLE,
                "Authorization Role",
                """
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
            """,
                "Framework-managed authorization role type");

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
                        AUTH_NODE_ID,
                        AUTH_TYPE_ID,
                        "Framework Authorization",
                        NodeStatus.ACTIVE.code(),
                        PLATFORM_NODE_ID,
                        PLATFORM_NODE_ID,
                        "Framework-owned Auth administration entry Node")
                .onConflict(Tables.FW_NODE.ID)
                .doNothing()
                .execute();

        int authNodeCount =
                dsl.fetchCount(
                        Tables.FW_NODE,
                        Tables.FW_NODE
                                .ID
                                .eq(AUTH_NODE_ID)
                                .and(Tables.FW_NODE.TYPE_ID.eq(AUTH_TYPE_ID))
                                .and(Tables.FW_NODE.NAME.eq("Framework Authorization"))
                                .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code()))
                                .and(Tables.FW_NODE.OWNER_NODE_ID.eq(PLATFORM_NODE_ID))
                                .and(Tables.FW_NODE.PARENT_NODE_ID.eq(PLATFORM_NODE_ID)));
        if (authNodeCount != 1) {
            throw new IllegalStateException(
                    "Reserved Framework Authorization Node conflicts with existing identity");
        }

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
                        PLUGIN_NODE_ID,
                        PLUGIN_TYPE_ID,
                        "Framework Plugin Administration",
                        NodeStatus.ACTIVE.code(),
                        PLATFORM_NODE_ID,
                        PLATFORM_NODE_ID,
                        "Framework-owned plugin service grant administration Node")
                .onConflict(Tables.FW_NODE.ID)
                .doNothing()
                .execute();

        int pluginNodeCount =
                dsl.fetchCount(
                        Tables.FW_NODE,
                        Tables.FW_NODE
                                .ID
                                .eq(PLUGIN_NODE_ID)
                                .and(Tables.FW_NODE.TYPE_ID.eq(PLUGIN_TYPE_ID))
                                .and(Tables.FW_NODE.NAME.eq("Framework Plugin Administration"))
                                .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code()))
                                .and(Tables.FW_NODE.OWNER_NODE_ID.eq(PLATFORM_NODE_ID))
                                .and(Tables.FW_NODE.PARENT_NODE_ID.eq(PLATFORM_NODE_ID)));
        if (pluginNodeCount != 1) {
            throw new IllegalStateException(
                    "Reserved Framework Plugin Administration Node conflicts with existing identity");
        }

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
                        SECRET_NODE_ID,
                        SECRET_TYPE_ID,
                        "Framework Secret Center",
                        NodeStatus.ACTIVE.code(),
                        PLATFORM_NODE_ID,
                        PLATFORM_NODE_ID,
                        "Framework-owned Secret Center administration Node")
                .onConflict(Tables.FW_NODE.ID)
                .doNothing()
                .execute();

        int secretNodeCount =
                dsl.fetchCount(
                        Tables.FW_NODE,
                        Tables.FW_NODE
                                .ID
                                .eq(SECRET_NODE_ID)
                                .and(Tables.FW_NODE.TYPE_ID.eq(SECRET_TYPE_ID))
                                .and(Tables.FW_NODE.NAME.eq("Framework Secret Center"))
                                .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code()))
                                .and(Tables.FW_NODE.OWNER_NODE_ID.eq(PLATFORM_NODE_ID))
                                .and(Tables.FW_NODE.PARENT_NODE_ID.eq(PLATFORM_NODE_ID)));
        if (secretNodeCount != 1) {
            throw new IllegalStateException(
                    "Reserved Framework Secret Center Node conflicts with existing identity");
        }

        roleCatalog.reconcile();
        for (String action : CoreNodeRegistrar.administrativeActionIds())
            relations.ensurePlatformAdministratorActionGrant(PLATFORM_NODE_ID, action);
        for (String action : NodeCodes.pluginAdministrationActionIds())
            relations.ensurePlatformAdministratorActionGrant(PLUGIN_NODE_ID, action);
        for (String action : NodeCodes.secretAdministrationActionIds())
            relations.ensurePlatformAdministratorActionGrant(SECRET_NODE_ID, action);
        enrollInitialAdministratorIfConfigured();
        assertAdministratorContinuityWhenProvisioned();

        int typeCount =
                dsl.fetchCount(
                        Tables.FW_NODE_TYPE,
                        Tables.FW_NODE_TYPE
                                .ID
                                .eq(PLATFORM_TYPE_ID)
                                .and(Tables.FW_NODE_TYPE.NAMESPACE.eq(NodeCodes.NAMESPACE_SYS))
                                .and(Tables.FW_NODE_TYPE.CODE.eq(NodeCodes.TYPE_PLATFORM))
                                .and(Tables.FW_NODE_TYPE.STATUS.eq(NodeTypeStatus.ACTIVE.code())));
        int nodeCount =
                dsl.fetchCount(
                        Tables.FW_NODE,
                        Tables.FW_NODE
                                .ID
                                .eq(PLATFORM_NODE_ID)
                                .and(Tables.FW_NODE.TYPE_ID.eq(PLATFORM_TYPE_ID))
                                .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code()))
                                .and(Tables.FW_NODE.OWNER_NODE_ID.eq(PLATFORM_NODE_ID))
                                .and(Tables.FW_NODE.PARENT_NODE_ID.isNull()));
        if (typeCount != 1 || nodeCount != 1) {
            throw new IllegalStateException(
                    "Existing platform root records conflict with reserved platform identity");
        }
    }

    /**
     * One-time operator-controlled enrollment. Existing relation history is never reactivated by
     * restarting the application, even when this property remains set.
     */
    private void assertAdministratorContinuityWhenProvisioned() {
        String state =
                dsl.select(Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS)
                        .from(Tables.FW_PLATFORM_BOOTSTRAP_STATE)
                        .where(
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATE_KEY.eq(
                                        PlatformBootstrapState.INITIAL_ADMINISTRATOR))
                        .fetchOne(Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS);
        if (state == null)
            throw new IllegalStateException("Initial administrator bootstrap-state row is missing");
        if (!PlatformBootstrapState.COMPLETED.equals(state)) return;

        var human = Tables.FW_NODE.as("continuity_human");
        var membership = Tables.FW_NODE_RELATION.as("continuity_membership");
        var role = Tables.FW_NODE.as("continuity_role");
        boolean permanentAdministratorExists =
                dsl.fetchExists(
                        dsl.selectOne()
                                .from(human)
                                .join(membership)
                                .on(
                                        membership
                                                .SOURCE_NODE_ID
                                                .eq(human.ID)
                                                .and(
                                                        membership.SOURCE_NODE_TYPE_ID.eq(
                                                                HUMAN_IDENTITY_TYPE_ID)))
                                .join(role)
                                .on(role.ID.eq(membership.TARGET_NODE_ID))
                                .where(
                                        human.TYPE_ID
                                                .eq(HUMAN_IDENTITY_TYPE_ID)
                                                .and(human.STATUS.eq(NodeStatus.ACTIVE.code()))
                                                .and(
                                                        membership.TARGET_NODE_ID.eq(
                                                                PLATFORM_ADMINISTRATOR_ROLE_ID))
                                                .and(
                                                        membership.DECLARED_BY_NODE_ID.eq(
                                                                PLATFORM_NODE_ID))
                                                .and(
                                                        membership.RELATION_TYPE.eq(
                                                                NodeCodes.AUTH_MEMBER_OF))
                                                .and(
                                                        membership.STATUS.eq(
                                                                NodeRelationStatus.ACTIVE.code()))
                                                .and(
                                                        membership.VALID_FROM.le(
                                                                org.jooq.impl.DSL
                                                                        .currentOffsetDateTime()))
                                                .and(membership.VALID_UNTIL.isNull())
                                                .and(role.TYPE_ID.eq(AUTH_ROLE_TYPE_ID))
                                                .and(role.STATUS.eq(NodeStatus.ACTIVE.code()))));
        if (!permanentAdministratorExists)
            throw new IllegalStateException(
                    "Platform Administrator continuity violation: completed bootstrap has no active permanent administrator");
    }

    private void enrollInitialAdministratorIfConfigured() {
        if (bootstrapAdministratorHumanNodeId == null
                || bootstrapAdministratorHumanNodeId.isBlank()) return;
        final UUID humanNodeId;
        try {
            humanNodeId = UUID.fromString(bootstrapAdministratorHumanNodeId);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "framework.auth.bootstrap-administrator-human-node-id must be a UUID",
                    exception);
        }
        int humanCount =
                dsl.fetchCount(
                        Tables.FW_NODE,
                        Tables.FW_NODE
                                .ID
                                .eq(humanNodeId)
                                .and(Tables.FW_NODE.TYPE_ID.eq(HUMAN_IDENTITY_TYPE_ID))
                                .and(Tables.FW_NODE.STATUS.eq(NodeStatus.ACTIVE.code())));
        if (humanCount != 1)
            throw new IllegalStateException(
                    "Configured bootstrap administrator must be an active HUMAN Node");

        String bootstrapState =
                dsl.select(Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS)
                        .from(Tables.FW_PLATFORM_BOOTSTRAP_STATE)
                        .where(
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATE_KEY.eq(
                                        PlatformBootstrapState.INITIAL_ADMINISTRATOR))
                        .forUpdate()
                        .fetchOne(Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS);
        if (!PlatformBootstrapState.PENDING.equals(bootstrapState))
            throw new IllegalStateException(
                    "Initial Platform Administrator bootstrap is already completed; remove the bootstrap identity setting");

        int existingHistory =
                dsl.fetchCount(
                        Tables.FW_NODE_RELATION,
                        Tables.FW_NODE_RELATION
                                .SOURCE_NODE_ID
                                .eq(humanNodeId)
                                .and(
                                        Tables.FW_NODE_RELATION.TARGET_NODE_ID.eq(
                                                PLATFORM_ADMINISTRATOR_ROLE_ID))
                                .and(
                                        Tables.FW_NODE_RELATION.RELATION_TYPE.eq(
                                                NodeCodes.AUTH_MEMBER_OF)));
        if (existingHistory > 0)
            throw new IllegalStateException(
                    "Configured bootstrap HUMAN already has administrator membership history; automatic reactivation is forbidden");

        var administratorRole =
                dsl.select(Tables.FW_NODE.ID, Tables.FW_NODE.TYPE_ID, Tables.FW_NODE.STATUS)
                        .from(Tables.FW_NODE)
                        .where(Tables.FW_NODE.ID.eq(PLATFORM_ADMINISTRATOR_ROLE_ID))
                        .forUpdate()
                        .fetchOne();
        if (administratorRole == null
                || !AUTH_ROLE_TYPE_ID.equals(administratorRole.get(Tables.FW_NODE.TYPE_ID))
                || !NodeStatus.ACTIVE.code().equals(administratorRole.get(Tables.FW_NODE.STATUS)))
            throw new IllegalStateException(
                    "Reserved Platform Administrator role is missing or inactive");

        try {
            relations.createPlatformManaged(
                    new NodeRelationDtos.CreateRequest(
                            humanNodeId,
                            NodeCodes.AUTH_MEMBER_OF,
                            PLATFORM_ADMINISTRATOR_ROLE_ID,
                            PLATFORM_NODE_ID,
                            null,
                            null,
                            objectMapper.createObjectNode()));
            int completed =
                    dsl.update(Tables.FW_PLATFORM_BOOTSTRAP_STATE)
                            .set(
                                    Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS,
                                    PlatformBootstrapState.COMPLETED)
                            .set(Tables.FW_PLATFORM_BOOTSTRAP_STATE.HUMAN_NODE_ID, humanNodeId)
                            .set(
                                    Tables.FW_PLATFORM_BOOTSTRAP_STATE.COMPLETED_AT,
                                    org.jooq.impl.DSL.currentOffsetDateTime())
                            .where(
                                    Tables.FW_PLATFORM_BOOTSTRAP_STATE
                                            .STATE_KEY
                                            .eq(PlatformBootstrapState.INITIAL_ADMINISTRATOR)
                                            .and(
                                                    Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS.eq(
                                                            PlatformBootstrapState.PENDING)))
                            .execute();
            if (completed != 1)
                throw new IllegalStateException(
                        "Initial Platform Administrator bootstrap-state transition failed");
        } catch (RuntimeException exception) {
            throw new IllegalStateException(
                    "Could not enroll configured initial Platform Administrator", exception);
        }
    }

    private void assertAppSuspensionRelationRule() {
        int count =
                dsl.fetchCount(
                        Tables.FW_NODE_TYPE,
                        Tables.FW_NODE_TYPE
                                .ID
                                .eq(APP_TYPE_ID)
                                .and(Tables.FW_NODE_TYPE.NAMESPACE.eq(NodeCodes.NAMESPACE_SYS))
                                .and(Tables.FW_NODE_TYPE.CODE.eq(NodeCodes.TYPE_APP))
                                .and(
                                        condition(
                                                "{0}->'outgoing' @> {1}",
                                                Tables.FW_NODE_TYPE.RELATION_RULES,
                                                val(
                                                        JSONB.valueOf(
                                                                APP_SUSPENDED_RULE_FRAGMENT
                                                                        .trim())))));
        if (count != 1)
            throw new IllegalStateException(
                    "APP NodeType must declare the reserved APP.SUSPENDED relation rule");
    }

    private void ensureAppAttributesSchema() {
        dsl.update(Tables.FW_NODE_TYPE)
                .set(Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA, APP_ATTRIBUTES_SCHEMA)
                .set(Tables.FW_NODE_TYPE.UPDATED_AT, org.jooq.impl.DSL.currentOffsetDateTime())
                .where(
                        Tables.FW_NODE_TYPE
                                .ID
                                .eq(APP_TYPE_ID)
                                .and(Tables.FW_NODE_TYPE.NAMESPACE.eq(NodeCodes.NAMESPACE_SYS))
                                .and(Tables.FW_NODE_TYPE.CODE.eq(NodeCodes.TYPE_APP)))
                .execute();
    }

    private void insertSystemType(
            UUID id, String code, String name, String relationRules, String description) {
        insertSystemType(id, code, name, EMPTY_OBJECT_SCHEMA, relationRules, description);
    }

    private void insertSystemType(
            UUID id,
            String code,
            String name,
            JSONB attributesSchema,
            String relationRules,
            String description) {
        dsl.insertInto(Tables.FW_NODE_TYPE)
                .columns(
                        Tables.FW_NODE_TYPE.ID,
                        Tables.FW_NODE_TYPE.NAMESPACE,
                        Tables.FW_NODE_TYPE.CODE,
                        Tables.FW_NODE_TYPE.NAME,
                        Tables.FW_NODE_TYPE.REGISTERED_BY_NODE_ID,
                        Tables.FW_NODE_TYPE.STATUS,
                        Tables.FW_NODE_TYPE.ATTRIBUTES_SCHEMA,
                        Tables.FW_NODE_TYPE.RELATION_RULES,
                        Tables.FW_NODE_TYPE.LIFECYCLE_RULES,
                        Tables.FW_NODE_TYPE.PARENT_RULES,
                        Tables.FW_NODE_TYPE.DESCRIPTION)
                .values(
                        id,
                        NodeCodes.NAMESPACE_SYS,
                        code,
                        name,
                        PLATFORM_NODE_ID,
                        NodeTypeStatus.ACTIVE.code(),
                        attributesSchema,
                        JSONB.valueOf(relationRules),
                        EMPTY_OBJECT,
                        EMPTY_OBJECT,
                        description)
                .onConflict(Tables.FW_NODE_TYPE.ID)
                .doNothing()
                .execute();
        int count =
                dsl.fetchCount(
                        Tables.FW_NODE_TYPE,
                        Tables.FW_NODE_TYPE
                                .ID
                                .eq(id)
                                .and(Tables.FW_NODE_TYPE.NAMESPACE.eq(NodeCodes.NAMESPACE_SYS))
                                .and(Tables.FW_NODE_TYPE.CODE.eq(code))
                                .and(Tables.FW_NODE_TYPE.STATUS.eq(NodeTypeStatus.ACTIVE.code()))
                                .and(
                                        Tables.FW_NODE_TYPE.REGISTERED_BY_NODE_ID.eq(
                                                PLATFORM_NODE_ID)));
        if (count != 1) {
            throw new IllegalStateException(
                    "Existing system NodeType conflicts with reserved identity: SYS/" + code);
        }
    }
}
