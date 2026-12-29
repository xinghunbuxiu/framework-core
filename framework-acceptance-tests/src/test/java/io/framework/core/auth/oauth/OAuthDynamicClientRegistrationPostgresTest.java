package io.framework.core.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.FrameworkEndpointPolicy;
import io.framework.auth.internal.oauth.OAuthClientAuditRepository;
import io.framework.auth.internal.oauth.OAuthClientService;
import io.framework.auth.internal.oauth.OAuthCodes;
import io.framework.auth.internal.oauth.OAuthDynamicClientRegistrationDtos;
import io.framework.auth.internal.oauth.OAuthDynamicClientRegistrationException;
import io.framework.auth.internal.oauth.OAuthDynamicClientRegistrationProperties;
import io.framework.auth.internal.oauth.OAuthDynamicClientRegistrationService;
import io.framework.auth.internal.oauth.OAuthDynamicRegistrationCodes;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.plugin.LocalPostgresSupport;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class OAuthDynamicClientRegistrationPostgresTest {
    private static final String DATABASE = "framework_oauth_dcr_test";
    private static final String RESOURCE = "https://framework.example.test/mcp";

    private Connection connection;
    private DSLContext dsl;
    private TransactionTemplate transactions;

    @BeforeEach
    void setUp() throws Exception {
        LocalPostgresSupport.recreateDatabase(DATABASE);
        connection =
                DriverManager.getConnection(
                        LocalPostgresSupport.jdbcUrl(DATABASE),
                        LocalPostgresSupport.USER,
                        LocalPostgresSupport.PASSWORD);
        connection.setAutoCommit(true);
        var dataSource = new SingleConnectionDataSource(connection, true);
        dsl = DSL.using(new TransactionAwareDataSourceProxy(dataSource), SQLDialect.POSTGRES);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));

        try (var statement = connection.createStatement()) {
            statement.execute(
                    "DROP TABLE IF EXISTS fw_auth_oauth_dynamic_registration_attempt CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_client_audit_event CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_client CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_node CASCADE");
            statement.execute(
                    """
                CREATE TABLE fw_node (
                    id UUID PRIMARY KEY,
                    type_id UUID,
                    status VARCHAR(16) NOT NULL,
                    revision BIGINT NOT NULL
                )
                """);
        }
        executeMigration("V34__oauth_client_registry.sql");
        executeMigration("V42__oauth_client_lifecycle_audit.sql");
        executeMigration("V129__oauth_dynamic_client_registration.sql");
        dsl.insertInto(io.framework.core.jooq.Tables.FW_NODE)
                .columns(
                        io.framework.core.jooq.Tables.FW_NODE.ID,
                        io.framework.core.jooq.Tables.FW_NODE.TYPE_ID,
                        io.framework.core.jooq.Tables.FW_NODE.STATUS,
                        io.framework.core.jooq.Tables.FW_NODE.REVISION)
                .values(
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        PlatformBootstrap.PLATFORM_TYPE_ID,
                        "ACTIVE",
                        1L)
                .execute();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection != null) connection.close();
    }

    @Test
    void registersOnlyPublicMcpClientAndPersistsSystemAudit() {
        var service = service(10);
        var response = transactions.execute(status -> service.register(validRequest()));

        assertThat(response).isNotNull();
        assertThat(response.clientId()).startsWith("fwo_");
        assertThat(response.tokenEndpointAuthMethod()).isEqualTo(OAuthCodes.AUTH_METHOD_NONE);
        assertThat(response.scope()).isEqualTo("mcp:tools");
        assertThat(
                        dsl.fetchOne(
                                """
            SELECT client_type, client_secret_hash, registration_source, created_by_node_id
            FROM fw_auth_oauth_client WHERE client_id=?
            """,
                                response.clientId()))
                .satisfies(
                        row -> {
                            assertThat(row.get("client_type")).isEqualTo("PUBLIC");
                            assertThat(row.get("client_secret_hash")).isNull();
                            assertThat(row.get("registration_source")).isEqualTo("DYNAMIC");
                            assertThat(row.get("created_by_node_id"))
                                    .isEqualTo(PlatformBootstrap.PLATFORM_NODE_ID);
                        });
        assertThat(
                        dsl.fetchOne(
                                """
            SELECT actor_type, reason_code FROM fw_auth_oauth_client_audit_event
            WHERE client_id=?
            """,
                                response.clientId()))
                .satisfies(
                        row -> {
                            assertThat(row.get("actor_type")).isEqualTo("SYSTEM");
                            assertThat(row.get("reason_code")).isEqualTo("DYNAMIC_REGISTERED");
                        });
        assertThat(
                        dsl.fetchOne(
                                """
            SELECT outcome, reason_code FROM fw_auth_oauth_dynamic_registration_attempt
            """))
                .satisfies(
                        row -> {
                            assertThat(row.get("outcome")).isEqualTo("REGISTERED");
                            assertThat(row.get("reason_code")).isEqualTo("DYNAMIC_REGISTERED");
                        });
    }

    @Test
    void rejectsUnsafeRedirectAndCommitsRejectedAttempt() {
        var service = service(10);
        var invalid =
                new OAuthDynamicClientRegistrationDtos.RegistrationRequest(
                        List.of("http://remote.example.test/callback"),
                        OAuthCodes.AUTH_METHOD_NONE,
                        List.of(
                                OAuthCodes.GRANT_AUTHORIZATION_CODE,
                                OAuthCodes.GRANT_REFRESH_TOKEN),
                        List.of(OAuthCodes.RESPONSE_CODE),
                        "Unsafe client",
                        "mcp:tools");
        AtomicReference<OAuthDynamicClientRegistrationException> failure = new AtomicReference<>();

        transactions.executeWithoutResult(
                status -> {
                    try {
                        service.register(invalid);
                    } catch (OAuthDynamicClientRegistrationException exception) {
                        failure.set(exception);
                    }
                });

        assertThat(failure.get()).isNotNull();
        assertThat(failure.get().error())
                .isEqualTo(OAuthDynamicRegistrationCodes.ERROR_INVALID_REDIRECT_URI);
        assertThat(dsl.fetchCount(io.framework.auth.internal.jooq.Tables.FW_AUTH_OAUTH_CLIENT))
                .isZero();
        assertThat(
                        dsl.fetchOne(
                                """
            SELECT outcome, reason_code FROM fw_auth_oauth_dynamic_registration_attempt
            """))
                .satisfies(
                        row -> {
                            assertThat(row.get("outcome")).isEqualTo("REJECTED");
                            assertThat(row.get("reason_code")).isEqualTo("INVALID_REDIRECT_URI");
                        });
    }

    @Test
    void enforcesDatabaseWindowRateLimit() {
        var service = service(1);
        transactions.execute(status -> service.register(validRequest()));
        AtomicReference<OAuthDynamicClientRegistrationException> failure = new AtomicReference<>();

        transactions.executeWithoutResult(
                status -> {
                    try {
                        service.register(validRequest());
                    } catch (OAuthDynamicClientRegistrationException exception) {
                        failure.set(exception);
                    }
                });

        assertThat(failure.get()).isNotNull();
        assertThat(failure.get().status().value()).isEqualTo(429);
        assertThat(dsl.fetchCount(io.framework.auth.internal.jooq.Tables.FW_AUTH_OAUTH_CLIENT))
                .isEqualTo(1);
    }

    private OAuthDynamicClientRegistrationService service(int maxAttempts) {
        var endpointPolicy = new FrameworkEndpointPolicy(false);
        var clients =
                new OAuthClientService(
                        dsl,
                        new ObjectMapper(),
                        org.mockito.Mockito.mock(PlatformAdministratorGuard.class),
                        new OAuthClientAuditRepository(dsl),
                        endpointPolicy);
        var properties = new OAuthDynamicClientRegistrationProperties();
        properties.setEnabled(true);
        properties.setWindow(Duration.ofMinutes(1));
        properties.setMaxAttemptsPerWindow(maxAttempts);
        return new OAuthDynamicClientRegistrationService(
                dsl, clients, properties, Clock.systemUTC(), RESOURCE, endpointPolicy);
    }

    private OAuthDynamicClientRegistrationDtos.RegistrationRequest validRequest() {
        return new OAuthDynamicClientRegistrationDtos.RegistrationRequest(
                List.of("http://127.0.0.1:1455/callback"),
                OAuthCodes.AUTH_METHOD_NONE,
                List.of(OAuthCodes.GRANT_AUTHORIZATION_CODE, OAuthCodes.GRANT_REFRESH_TOKEN),
                List.of(OAuthCodes.RESPONSE_CODE),
                "Codex Agent Host",
                "mcp:tools");
    }

    private void executeMigration(String name) throws Exception {
        var resource = new ClassPathResource("db/migration/" + name);
        String sql = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
