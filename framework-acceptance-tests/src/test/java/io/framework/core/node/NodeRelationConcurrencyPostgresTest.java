package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.FrameworkCoreApplication;
import io.framework.testing.PostgresTestDatabase;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(classes = FrameworkCoreApplication.class)
@Import(NodeRelationRaceWriter.class)
class NodeRelationConcurrencyPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_relation_concurrency");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add(
                "framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
    }

    @Autowired PlatformBootstrap bootstrap;
    @Autowired NodeTypeService nodeTypes;
    @Autowired NodeService nodes;
    @Autowired NodeRelationRaceWriter raceWriter;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM fw_auth_service_credential_audit_event");
        jdbc.update("DELETE FROM fw_auth_client_credential");
        jdbc.update("DELETE FROM fw_auth_oauth_grant_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_session_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_refresh_token");
        jdbc.update("DELETE FROM fw_auth_human_session");
        jdbc.update("DELETE FROM fw_auth_human_credential_audit_event");
        jdbc.update("DELETE FROM fw_auth_human_credential");
        jdbc.update("DELETE FROM fw_app_action_request_review");
        jdbc.update("DELETE FROM fw_authz_decision_event");
        jdbc.update("DELETE FROM fw_node_relation_audit_event");
        jdbc.update("DELETE FROM fw_node_relation");
        jdbc.update("DELETE FROM fw_platform_role_catalog_entry");
        jdbc.update(
                "DELETE FROM fw_node_attr WHERE node_id NOT IN (?,?)",
                PlatformBootstrap.PLATFORM_NODE_ID,
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        jdbc.update(
                "DELETE FROM fw_node WHERE id NOT IN (?,?)",
                PlatformBootstrap.PLATFORM_NODE_ID,
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID);
        jdbc.update(
                "DELETE FROM fw_node_type WHERE id NOT IN (?,?,?,?,?,?)",
                PlatformBootstrap.PLATFORM_TYPE_ID,
                PlatformBootstrap.APP_TYPE_ID,
                PlatformBootstrap.APP_INSTANCE_TYPE_ID,
                PlatformBootstrap.SERVICE_IDENTITY_TYPE_ID,
                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                PlatformBootstrap.AUTH_ROLE_TYPE_ID);
        bootstrap.initialize();
    }

    @Test
    void globalUniquenessIsSerializedAcrossConcurrentCreates() throws Exception {
        UUID targetType = createType("MANY_TARGET", emptyRules());
        JsonNode rules =
                mapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[
              {"type":"USES","targetTypes":["APP.concurrent/MANY_TARGET"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL",
               "allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """);
        UUID sourceType = createType("MANY_SOURCE", rules);
        UUID source = activeNode(sourceType, "Concurrent source");
        UUID target = activeNode(targetType, "Concurrent target");

        List<Outcome> outcomes =
                race(request(source, "USES", target), request(source, "USES", target));

        assertOneAcceptedOneConflict(outcomes);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_node_relation
            WHERE source_node_id=? AND target_node_id=? AND relation_type='USES' AND status='ACTIVE'
            """,
                                Integer.class,
                                source,
                                target))
                .isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_node_relation_audit_event
            WHERE relation_id IN (
              SELECT id FROM fw_node_relation
              WHERE source_node_id=? AND target_node_id=? AND relation_type='USES'
            ) AND operation='CREATE' AND decision='ALLOW'
            """,
                                Integer.class,
                                source,
                                target))
                .isEqualTo(1);
    }

    @Test
    void oneToOneCardinalitySerializesBothOutgoingAndIncomingEndpoints() throws Exception {
        JsonNode rules =
                mapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[
              {"type":"SINGLE","targetTypes":["APP.concurrent/TARGET"],
               "cardinality":"ONE_TO_ONE","uniqueness":"GLOBAL",
               "allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """);
        UUID sourceType = createType("SOURCE", rules);
        UUID targetType = createType("TARGET", emptyRules());

        UUID sharedSource = activeNode(sourceType, "Shared source");
        UUID targetA = activeNode(targetType, "Target A");
        UUID targetB = activeNode(targetType, "Target B");
        assertOneAcceptedOneConflict(
                race(
                        request(sharedSource, "SINGLE", targetA),
                        request(sharedSource, "SINGLE", targetB)));

        UUID sourceA = activeNode(sourceType, "Source A");
        UUID sourceB = activeNode(sourceType, "Source B");
        UUID sharedTarget = activeNode(targetType, "Shared target");
        assertOneAcceptedOneConflict(
                race(
                        request(sourceA, "SINGLE", sharedTarget),
                        request(sourceB, "SINGLE", sharedTarget)));

        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_node_relation
            WHERE relation_type='SINGLE' AND status='ACTIVE'
            """,
                                Integer.class))
                .isEqualTo(2);
    }

    @Test
    void acyclicGraphLockPreventsConcurrentReverseEdges() throws Exception {
        JsonNode rules =
                mapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[
              {"type":"LINK","targetTypes":["APP.concurrent/GRAPH"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL",
               "allowSelf":false,"acyclic":true,"declarerPolicy":"PLATFORM_ONLY"}
            ]}
            """);
        UUID graphType = createType("GRAPH", rules);
        UUID nodeA = activeNode(graphType, "Graph A");
        UUID nodeB = activeNode(graphType, "Graph B");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch firstCreated = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        try {
            Future<NodeRelationDtos.RelationView> first =
                    executor.submit(
                            () ->
                                    raceWriter.createAndHold(
                                            request(nodeA, "LINK", nodeB),
                                            firstCreated,
                                            releaseFirst));
            if (!firstCreated.await(10, TimeUnit.SECONDS))
                throw new IllegalStateException(
                        "First graph mutation did not reach its held transaction");

            Boolean graphLockAvailable =
                    jdbc.queryForObject(
                            """
                SELECT pg_try_advisory_xact_lock(hashtextextended(?, 0))
                """,
                            Boolean.class,
                            "node-relation:graph:" + graphType + ":LINK");
            assertThat(graphLockAvailable).isFalse();

            Future<Outcome> second =
                    executor.submit(
                            () -> {
                                try {
                                    var relation =
                                            raceWriter.createAndSignalStart(
                                                    request(nodeB, "LINK", nodeA), secondEntered);
                                    return new Outcome(true, 200, relation.id());
                                } catch (ResponseStatusException exception) {
                                    return new Outcome(
                                            false, exception.getStatusCode().value(), null);
                                }
                            });
            if (!secondEntered.await(10, TimeUnit.SECONDS))
                throw new IllegalStateException(
                        "Second graph mutation did not enter its transaction");

            releaseFirst.countDown();
            var firstRelation = first.get(10, TimeUnit.SECONDS);
            Outcome firstOutcome = new Outcome(true, 200, firstRelation.id());
            assertOneAcceptedOneConflict(List.of(firstOutcome, second.get(10, TimeUnit.SECONDS)));
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }

        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_node_relation
            WHERE source_node_type_id=? AND relation_type='LINK' AND status='ACTIVE'
            """,
                                Integer.class,
                                graphType))
                .isEqualTo(1);
    }

    private UUID createType(String code, JsonNode relationRules) {
        return nodeTypes
                .create(
                        new NodeTypeDtos.CreateRequest(
                                "APP.concurrent",
                                code,
                                code,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                null,
                                relationRules,
                                null,
                                null,
                                null))
                .id();
    }

    private JsonNode emptyRules() {
        return mapper.createObjectNode()
                .put("schemaVersion", 2)
                .set("outgoing", mapper.createArrayNode());
    }

    private UUID activeNode(UUID typeId, String name) {
        var attrs =
                PlatformBootstrap.APP_TYPE_ID.equals(typeId)
                        ? mapper.createObjectNode()
                                .put(
                                        "appCode",
                                        "test."
                                                + name.toLowerCase()
                                                        .replaceAll("[^a-z0-9]+", ".")
                                                        .replaceAll("^\\.|\\.$", ""))
                        : null;
        var pending =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                typeId,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                name,
                                null,
                                attrs));
        return nodes.activatePending(pending.id(), pending.revision()).id();
    }

    private NodeRelationDtos.CreateRequest request(UUID source, String relationType, UUID target) {
        return new NodeRelationDtos.CreateRequest(
                source,
                relationType,
                target,
                PlatformBootstrap.PLATFORM_NODE_ID,
                null,
                null,
                mapper.createObjectNode());
    }

    private List<Outcome> race(
            NodeRelationDtos.CreateRequest first, NodeRelationDtos.CreateRequest second)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Outcome> left = executor.submit(() -> attempt(first, ready, start));
            Future<Outcome> right = executor.submit(() -> attempt(second, ready, start));
            if (!ready.await(10, TimeUnit.SECONDS))
                throw new IllegalStateException(
                        "Concurrent relation writers did not reach the start barrier");
            start.countDown();
            return List.of(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    private Outcome attempt(
            NodeRelationDtos.CreateRequest request, CountDownLatch ready, CountDownLatch start)
            throws InterruptedException {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS))
            throw new IllegalStateException("Concurrent relation start barrier timed out");
        try {
            var created = raceWriter.create(request);
            return new Outcome(true, 200, created.id());
        } catch (ResponseStatusException exception) {
            return new Outcome(false, exception.getStatusCode().value(), null);
        }
    }

    private void assertOneAcceptedOneConflict(List<Outcome> outcomes) {
        assertThat(outcomes).filteredOn(Outcome::created).hasSize(1);
        assertThat(outcomes).filteredOn(outcome -> outcome.statusCode() == 409).hasSize(1);
    }

    private record Outcome(boolean created, int statusCode, UUID relationId) {}
}
