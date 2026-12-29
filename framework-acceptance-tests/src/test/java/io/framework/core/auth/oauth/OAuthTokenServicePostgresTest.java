package io.framework.core.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.oauth.OAuthAuthorizationCodeAuditRepository;
import io.framework.auth.internal.oauth.OAuthAuthorizationCodeExchangeCoordinator;
import io.framework.auth.internal.oauth.OAuthAuthorizationService;
import io.framework.auth.internal.oauth.OAuthClientAuditRepository;
import io.framework.auth.internal.oauth.OAuthClientDtos;
import io.framework.auth.internal.oauth.OAuthClientService;
import io.framework.auth.internal.oauth.OAuthGrantAuditRepository;
import io.framework.auth.internal.oauth.OAuthGrantLifecycleService;
import io.framework.auth.internal.oauth.OAuthRefreshTokenAuditRepository;
import io.framework.auth.internal.oauth.OAuthTokenEvents;
import io.framework.auth.internal.oauth.OAuthTokenIntrospectionService;
import io.framework.auth.internal.oauth.OAuthTokenIssuer;
import io.framework.auth.internal.oauth.OAuthTokenService;
import io.framework.core.authorization.PlatformAdministratorGuard;
import io.framework.core.node.PlatformBootstrap;
import io.framework.testing.PostgresTestDatabase;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class OAuthTokenServicePostgresTest {

    private static final String CLIENT_ID = "client-a";

    private static final String RESOURCE = "https://a.example/mcp";

    private static final String REDIRECT = "https://client.example/callback";

    private static final String VERIFIER =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ012";

    private static final UUID HUMAN_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private static final UUID SESSION_ID = UUID.fromString("00000000-0000-4000-8000-000000000002");

    private static final UUID CREDENTIAL_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000005");

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("oauth_token_service");

    private Connection connection;

    private DSLContext dsl;

    private OAuthTokenService tokens;

    private OAuthAuthorizationService authorizations;

    private OAuthClientService clients;

    private PlatformAdministratorGuard administrators;

    private OAuthAuthorizationCodeExchangeCoordinator codeExchanges;

    private OAuthGrantAuditRepository grantAudit;

    private TransactionTemplate transactions;

    private AuthenticatedContext human;

    @BeforeEach
    void setUp() throws Exception {
        connection =
                DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        connection.setAutoCommit(true);
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(connection, true);
        dsl = DSL.using(new TransactionAwareDataSourceProxy(dataSource), SQLDialect.POSTGRES);
        try (var statement = connection.createStatement()) {
            statement.execute(
                    "DROP TABLE IF EXISTS fw_auth_oauth_dynamic_registration_attempt CASCADE");
            statement.execute(
                    "DROP TABLE IF EXISTS fw_auth_gate_delegated_human_assertion CASCADE");
            statement.execute(
                    "DROP TABLE IF EXISTS fw_auth_oauth_refresh_token_audit_event CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_grant_audit_event CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_client_audit_event CASCADE");
            statement.execute(
                    "DROP TABLE IF EXISTS fw_auth_oauth_code_exchange_audit_event CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_pending_authorization CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_refresh_token CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_access_token CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_authorization_code CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_grant CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_oauth_client CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_human_session CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_auth_human_credential CASCADE");
            statement.execute("DROP TABLE IF EXISTS fw_node_relation CASCADE");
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
            statement.execute(
                    """
                CREATE TABLE fw_node_relation (
                    id UUID PRIMARY KEY,
                    source_node_id UUID NOT NULL,
                    source_node_type_id UUID NOT NULL,
                    target_node_id UUID NOT NULL,
                    declared_by_node_id UUID NOT NULL,
                    relation_type VARCHAR(64) NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    valid_from TIMESTAMPTZ NOT NULL,
                    valid_until TIMESTAMPTZ
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_auth_human_credential (
                    id UUID PRIMARY KEY,
                    human_identity_node_id UUID NOT NULL,
                    status VARCHAR(24) NOT NULL,
                    revision BIGINT NOT NULL
                )
                """);
            statement.execute(
                    """
                CREATE TABLE fw_auth_human_session (
                    id UUID PRIMARY KEY,
                    human_identity_node_id UUID NOT NULL,
                    human_credential_id UUID NOT NULL,
                    identity_revision BIGINT NOT NULL,
                    credential_revision BIGINT NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    expires_at TIMESTAMPTZ NOT NULL
                )
                """);
        }
        executeMigration("V131__identity_state_projection.sql");
        executeMigration("V34__oauth_client_registry.sql");
        executeMigration("V35__oauth_grants_and_tokens.sql");
        executeMigration("V36__oauth_grant_binding_constraints.sql");
        executeMigration("V37__oauth_pending_authorization.sql");
        executeMigration("V41__oauth_authorization_code_exchange_audit.sql");
        executeMigration("V42__oauth_client_lifecycle_audit.sql");
        executeMigration("V43__oauth_grant_lifecycle_audit.sql");
        executeMigration("V48__oauth_client_token_revocation.sql");
        executeMigration("V49__oauth_refresh_token_lifecycle_audit.sql");
        executeMigration("V50__gate_delegated_human_assertions.sql");
        executeMigration("V129__oauth_dynamic_client_registration.sql");
        try (var statement = connection.createStatement()) {
            statement.execute(
                    """
                INSERT INTO fw_auth_oauth_client
                  (id,client_id,client_name,client_type,token_endpoint_auth_method,
                   redirect_uris,grant_types,response_types,allowed_scopes,allowed_resources,
                   created_by_node_id)
                VALUES ('00000000-0000-4000-8000-000000000010','client-a','Client A','PUBLIC','none',
                   '["https://client.example/callback"]'::jsonb,
                   '["authorization_code","refresh_token"]'::jsonb,
                   '["code"]'::jsonb,'["mcp:tools"]'::jsonb,
                   '["https://a.example/mcp"]'::jsonb,
                   '00000000-0000-4000-8000-000000000001')
                """);
            statement.execute(
                    """
                INSERT INTO fw_auth_oauth_client
                  (id,client_id,client_name,client_type,token_endpoint_auth_method,
                   redirect_uris,grant_types,response_types,allowed_scopes,allowed_resources,
                   created_by_node_id)
                VALUES ('00000000-0000-4000-8000-000000000011','client-b','Client B','PUBLIC','none',
                   '["https://other-client.example/callback"]'::jsonb,
                   '["authorization_code","refresh_token"]'::jsonb,
                   '["code"]'::jsonb,'["mcp:tools"]'::jsonb,
                   '["https://a.example/mcp"]'::jsonb,
                   '00000000-0000-4000-8000-000000000001')
                """);
            statement.execute(
                    """
                INSERT INTO fw_node(id,type_id,status,revision) VALUES
                  ('%s','%s','ACTIVE',1),
                  ('%s','%s','ACTIVE',1),
                  ('%s','%s','ACTIVE',1)
                """
                            .formatted(
                                    PlatformBootstrap.PLATFORM_NODE_ID,
                                    PlatformBootstrap.PLATFORM_TYPE_ID,
                                    PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                                    PlatformBootstrap.AUTH_ROLE_TYPE_ID,
                                    HUMAN_ID,
                                    PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID));
            statement.execute(
                    """
                INSERT INTO fw_node_relation
                  (id,source_node_id,source_node_type_id,relation_type,target_node_id,
                   declared_by_node_id,status,valid_from,valid_until)
                VALUES ('%s','%s','%s','AUTH.MEMBER_OF','%s','%s','ACTIVE',CURRENT_TIMESTAMP,NULL)
                """
                            .formatted(
                                    UUID.randomUUID(),
                                    HUMAN_ID,
                                    PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                    PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                                    PlatformBootstrap.PLATFORM_NODE_ID));
            statement.execute(
                    """
                INSERT INTO fw_auth_human_credential(id,human_identity_node_id,status,revision)
                VALUES ('%s','%s','ACTIVE',1)
                """
                            .formatted(CREDENTIAL_ID, HUMAN_ID));
            statement.execute(
                    """
                INSERT INTO fw_auth_human_session
                  (id,human_identity_node_id,human_credential_id,identity_revision,
                   credential_revision,status,expires_at)
                VALUES ('%s','%s','%s',1,1,'ACTIVE',CURRENT_TIMESTAMP + INTERVAL '30 days')
                """
                            .formatted(SESSION_ID, HUMAN_ID, CREDENTIAL_ID));
        }
        ObjectMapper mapper = new ObjectMapper();
        human =
                new AuthenticatedContext(
                        null, null, HUMAN_ID, Map.of("sessionId", SESSION_ID.toString()));
        administrators = new PlatformAdministratorGuard(dsl, Clock.systemUTC());
        OAuthAuthorizationCodeAuditRepository codeAudit =
                new OAuthAuthorizationCodeAuditRepository(dsl);
        OAuthClientAuditRepository clientAudit = new OAuthClientAuditRepository(dsl);
        grantAudit = new OAuthGrantAuditRepository(dsl);
        clients =
                new OAuthClientService(
                        dsl,
                        mapper,
                        administrators,
                        clientAudit,
                        new io.framework.api.security.FrameworkEndpointPolicy(false));
        PlatformTransactionManager transactionManager =
                new DataSourceTransactionManager(dataSource);
        transactions = new TransactionTemplate(transactionManager);
        tokens =
                createTokenService(
                        dsl,
                        clients,
                        mapper,
                        codeAudit,
                        grantAudit,
                        new OAuthRefreshTokenAuditRepository(dsl));
        codeExchanges =
                new OAuthAuthorizationCodeExchangeCoordinator(
                        tokens, codeAudit, transactionManager);
        authorizations = new OAuthAuthorizationService(dsl, clients, mapper, grantAudit);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection != null) connection.close();
    }

    @Test
    void delegatedHumanAssertionIsServiceBoundAndConsumedOnlyOnce() throws Exception {
        String code = issueAuthorizationCode();
        var issuedOAuth =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                code,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        var source = tokens.introspect(issuedOAuth.accessToken(), RESOURCE);
        var sessions =
                org.mockito.Mockito.mock(
                        io.framework.auth.internal.human.HumanSessionService.class);
        org.mockito.Mockito.when(sessions.validate(SESSION_ID))
                .thenReturn(
                        new io.framework.api.auth.HumanPrincipal(HUMAN_ID, CREDENTIAL_ID, 1L, 1L));
        String audience = "https://framework.example.test/gate";
        var assertions =
                new io.framework.auth.internal.human.DelegatedHumanAssertionService(
                        dsl,
                        sessions,
                        tokens,
                        new ObjectMapper(),
                        "delegated-assertion-test-secret-at-least-32-bytes",
                        audience);
        var service =
                new AuthenticatedContext(
                        "mcp-service", PlatformBootstrap.PLATFORM_NODE_ID, null, Map.of());
        var issued =
                transactions.execute(
                        status -> assertions.issue(service, source, UUID.randomUUID()));
        String rawAssertion = issued.authorization().substring("Bearer ".length());
        String assertionHash = hash(rawAssertion);
        assertThat(issued.expiresIn()).isEqualTo(30);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT assertion_hash, consumed_at FROM fw_auth_gate_delegated_human_assertion
            WHERE assertion_hash=?
            """,
                                        assertionHash)
                                .get("consumed_at"))
                .isNull();
        var otherService =
                new AuthenticatedContext(
                        "other-service", PlatformBootstrap.PLATFORM_NODE_ID, null, Map.of());
        assertThatThrownBy(() -> assertions.consume(issued.authorization(), otherService))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_gate_delegated_human_assertion
            WHERE assertion_hash=?
            """,
                                        assertionHash)
                                .get("consumed_at"))
                .isNull();
        AuthenticatedContext delegated =
                transactions.execute(status -> assertions.consume(issued.authorization(), service));
        assertThat(delegated.humanNodeId()).isEqualTo(HUMAN_ID);
        assertThat(delegated.attributes()).containsEntry("delegated", true);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_gate_delegated_human_assertion
            WHERE assertion_hash=?
            """,
                                        assertionHash)
                                .get("consumed_at"))
                .isNotNull();
        assertThatThrownBy(
                        () ->
                                transactions.execute(
                                        status ->
                                                assertions.consume(
                                                        issued.authorization(), service)))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void consumedDelegatedAssertionSurvivesOuterBusinessTransactionRollback() throws Exception {
        String code = issueAuthorizationCode();
        var issuedOAuth =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                code,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        var source = tokens.introspect(issuedOAuth.accessToken(), RESOURCE);
        var sessions =
                org.mockito.Mockito.mock(
                        io.framework.auth.internal.human.HumanSessionService.class);
        org.mockito.Mockito.when(sessions.validate(SESSION_ID))
                .thenReturn(
                        new io.framework.api.auth.HumanPrincipal(HUMAN_ID, CREDENTIAL_ID, 1L, 1L));
        String secret = "delegated-assertion-test-secret-at-least-32-bytes";
        String audience = "https://framework.example.test/gate";
        var issuer =
                new io.framework.auth.internal.human.DelegatedHumanAssertionService(
                        dsl, sessions, tokens, new ObjectMapper(), secret, audience);
        var service =
                new AuthenticatedContext(
                        "mcp-service", PlatformBootstrap.PLATFORM_NODE_ID, null, Map.of());
        var issued =
                transactions.execute(status -> issuer.issue(service, source, UUID.randomUUID()));
        DriverManagerDataSource dataSource =
                new DriverManagerDataSource(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        DSLContext independentDsl =
                DSL.using(new TransactionAwareDataSourceProxy(dataSource), SQLDialect.POSTGRES);
        PlatformTransactionManager independentManager =
                new DataSourceTransactionManager(dataSource);
        var independentClients =
                new OAuthClientService(
                        independentDsl,
                        new ObjectMapper(),
                        administrators,
                        new OAuthClientAuditRepository(independentDsl),
                        new io.framework.api.security.FrameworkEndpointPolicy(false));
        var independentTokens =
                createTokenService(
                        independentDsl,
                        independentClients,
                        new ObjectMapper(),
                        new OAuthAuthorizationCodeAuditRepository(independentDsl),
                        new OAuthGrantAuditRepository(independentDsl),
                        new OAuthRefreshTokenAuditRepository(independentDsl));
        var consumer =
                new io.framework.auth.internal.human.DelegatedHumanAssertionService(
                        independentDsl,
                        sessions,
                        independentTokens,
                        new ObjectMapper(),
                        secret,
                        audience);
        var outer = new TransactionTemplate(independentManager);
        var oneTimeConsume = new TransactionTemplate(independentManager);
        oneTimeConsume.setPropagationBehavior(
                org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThatThrownBy(
                        () ->
                                outer.execute(
                                        status -> {
                                            oneTimeConsume.execute(
                                                    inner ->
                                                            consumer.consume(
                                                                    issued.authorization(),
                                                                    service));
                                            throw new IllegalStateException(
                                                    "Simulated Gate business-handler failure");
                                        }))
                .isInstanceOf(IllegalStateException.class);
        String rawAssertion = issued.authorization().substring("Bearer ".length());
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_gate_delegated_human_assertion
            WHERE assertion_hash=?
            """,
                                        hash(rawAssertion))
                                .get("consumed_at"))
                .isNotNull();
    }

    @Test
    void delegatedHumanAssertionConcurrentReplayHasExactlyOneWinner() throws Exception {
        String code = issueAuthorizationCode();
        var issuedOAuth =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                code,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        var source = tokens.introspect(issuedOAuth.accessToken(), RESOURCE);
        var sessions =
                org.mockito.Mockito.mock(
                        io.framework.auth.internal.human.HumanSessionService.class);
        org.mockito.Mockito.when(sessions.validate(SESSION_ID))
                .thenReturn(
                        new io.framework.api.auth.HumanPrincipal(HUMAN_ID, CREDENTIAL_ID, 1L, 1L));
        String secret = "delegated-assertion-test-secret-at-least-32-bytes";
        String audience = "https://framework.example.test/gate";
        var issuer =
                new io.framework.auth.internal.human.DelegatedHumanAssertionService(
                        dsl, sessions, tokens, new ObjectMapper(), secret, audience);
        var service =
                new AuthenticatedContext(
                        "mcp-service", PlatformBootstrap.PLATFORM_NODE_ID, null, Map.of());
        var issued =
                transactions.execute(status -> issuer.issue(service, source, UUID.randomUUID()));
        DriverManagerDataSource concurrentDataSource =
                new DriverManagerDataSource(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        DSLContext concurrentDsl =
                DSL.using(
                        new TransactionAwareDataSourceProxy(concurrentDataSource),
                        SQLDialect.POSTGRES);
        PlatformTransactionManager concurrentManager =
                new DataSourceTransactionManager(concurrentDataSource);
        var concurrentClients =
                new OAuthClientService(
                        concurrentDsl,
                        new ObjectMapper(),
                        administrators,
                        new OAuthClientAuditRepository(concurrentDsl),
                        new io.framework.api.security.FrameworkEndpointPolicy(false));
        var concurrentTokens =
                createTokenService(
                        concurrentDsl,
                        concurrentClients,
                        new ObjectMapper(),
                        new OAuthAuthorizationCodeAuditRepository(concurrentDsl),
                        new OAuthGrantAuditRepository(concurrentDsl),
                        new OAuthRefreshTokenAuditRepository(concurrentDsl));
        var concurrentAssertions =
                new io.framework.auth.internal.human.DelegatedHumanAssertionService(
                        concurrentDsl,
                        sessions,
                        concurrentTokens,
                        new ObjectMapper(),
                        secret,
                        audience);
        var concurrentTransactions = new TransactionTemplate(concurrentManager);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Boolean> attempt =
                    () -> {
                        ready.countDown();
                        if (!start.await(10, TimeUnit.SECONDS))
                            throw new IllegalStateException("Concurrent test start timed out");
                        try {
                            concurrentTransactions.execute(
                                    status ->
                                            concurrentAssertions.consume(
                                                    issued.authorization(), service));
                            return true;
                        } catch (ResponseStatusException rejected) {
                            return false;
                        }
                    };
            var first = executor.submit(attempt);
            var second = executor.submit(attempt);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            int successes =
                    (first.get(20, TimeUnit.SECONDS) ? 1 : 0)
                            + (second.get(20, TimeUnit.SECONDS) ? 1 : 0);
            assertThat(successes).isEqualTo(1);
        } finally {
            executor.shutdownNow();
        }
        String rawAssertion = issued.authorization().substring("Bearer ".length());
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_gate_delegated_human_assertion
            WHERE assertion_hash=?
            """,
                                        hash(rawAssertion))
                                .get("consumed_at"))
                .isNotNull();
    }

    @Test
    void rfc7009AccessTokenRevocationRevokesWholeGrantAndAuditsAuthenticatedClient()
            throws Exception {
        String code = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                code,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        UUID grantId =
                dsl.fetchOne(
                                """
            SELECT grant_id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(code))
                        .get("grant_id", UUID.class);
        UUID accessTokenId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_access_token WHERE token_hash=?
            """,
                                hash(issued.accessToken()))
                        .get("id", UUID.class);
        transactions.execute(
                status -> {
                    tokens.revoke(
                            new OAuthTokenService.TokenRevocationRequest(
                                    CLIENT_ID, issued.accessToken(), "refresh_token"),
                            null);
                    return null;
                });
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_grant WHERE id=?
            """,
                                        grantId)
                                .get("status", String.class))
                .isEqualTo("REVOKED");
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT revoked_at FROM fw_auth_oauth_access_token WHERE id=?
            """,
                                        accessTokenId)
                                .get("revoked_at"))
                .isNotNull();
        assertThat(
                        dsl.fetchExists(
                                dsl.selectOne()
                                        .from(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_REFRESH_TOKEN)
                                        .where(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_REFRESH_TOKEN
                                                        .GRANT_ID
                                                        .eq(grantId)
                                                        .and(
                                                                io.framework.auth.internal.jooq
                                                                        .Tables
                                                                        .FW_AUTH_OAUTH_REFRESH_TOKEN
                                                                        .REVOKED_AT.isNotNull()))))
                .isTrue();
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isFalse();
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT COUNT(*) AS event_count FROM fw_auth_oauth_grant_audit_event
            WHERE grant_id=? AND operation='REVOKE_CLIENT'
              AND actor_type='OAUTH_CLIENT' AND actor_client_id=?
              AND trigger_access_token_id=? AND trigger_refresh_token_id IS NULL
              AND reason_code='RFC7009_CLIENT_REQUESTED_REVOCATION'
            """,
                                        grantId,
                                        CLIENT_ID,
                                        accessTokenId)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void rfc7009RefreshTokenRevocationRevokesGrantAndAllTokenFamilies() throws Exception {
        String code = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                code,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        UUID grantId =
                dsl.fetchOne(
                                """
            SELECT grant_id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(code))
                        .get("grant_id", UUID.class);
        UUID refreshTokenId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_refresh_token WHERE token_hash=?
            """,
                                hash(issued.refreshToken()))
                        .get("id", UUID.class);
        transactions.execute(
                status -> {
                    tokens.revoke(
                            new OAuthTokenService.TokenRevocationRequest(
                                    CLIENT_ID, issued.refreshToken(), "refresh_token"),
                            null);
                    return null;
                });
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_grant WHERE id=?
            """,
                                        grantId)
                                .get("status", String.class))
                .isEqualTo("REVOKED");
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT revoked_at FROM fw_auth_oauth_refresh_token WHERE id=?
            """,
                                        refreshTokenId)
                                .get("revoked_at"))
                .isNotNull();
        assertThat(
                        dsl.fetchExists(
                                dsl.selectOne()
                                        .from(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN)
                                        .where(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN
                                                        .GRANT_ID
                                                        .eq(grantId)
                                                        .and(
                                                                io.framework.auth.internal.jooq
                                                                        .Tables
                                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN
                                                                        .REVOKED_AT.isNotNull()))))
                .isTrue();
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT COUNT(*) AS event_count FROM fw_auth_oauth_grant_audit_event
            WHERE grant_id=? AND operation='REVOKE_CLIENT'
              AND actor_type='OAUTH_CLIENT' AND actor_client_id=?
              AND trigger_refresh_token_id=? AND trigger_access_token_id IS NULL
              AND reason_code='RFC7009_CLIENT_REQUESTED_REVOCATION'
            """,
                                        grantId,
                                        CLIENT_ID,
                                        refreshTokenId)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void rfc7009UnknownOrForeignClientTokenIsAnIdempotentNoOp() throws Exception {
        String code = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                code,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        UUID grantId =
                dsl.fetchOne(
                                """
            SELECT grant_id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(code))
                        .get("grant_id", UUID.class);
        transactions.execute(
                status -> {
                    tokens.revoke(
                            new OAuthTokenService.TokenRevocationRequest(
                                    "client-b", issued.accessToken(), "access_token"),
                            null);
                    tokens.revoke(
                            new OAuthTokenService.TokenRevocationRequest(
                                    CLIENT_ID, "not-a-real-token", "access_token"),
                            null);
                    return null;
                });
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_grant WHERE id=?
            """,
                                        grantId)
                                .get("status", String.class))
                .isEqualTo("ACTIVE");
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isTrue();
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT COUNT(*) AS event_count FROM fw_auth_oauth_grant_audit_event
            WHERE grant_id=? AND operation='REVOKE_CLIENT'
            """,
                                        grantId)
                                .get("event_count", Integer.class))
                .isZero();
    }

    @Test
    void rfc7009ConsumedRefreshTokenIsAnInvalidNoOp() throws Exception {
        String code = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                code,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        var rotated =
                transactions.execute(
                        status ->
                                tokens.refresh(
                                        new OAuthTokenService.TokenRequest(
                                                "refresh_token",
                                                CLIENT_ID,
                                                null,
                                                null,
                                                null,
                                                issued.refreshToken(),
                                                RESOURCE),
                                        null));
        UUID grantId =
                dsl.fetchOne(
                                """
            SELECT grant_id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(code))
                        .get("grant_id", UUID.class);
        transactions.execute(
                status -> {
                    tokens.revoke(
                            new OAuthTokenService.TokenRevocationRequest(
                                    CLIENT_ID, issued.refreshToken(), "refresh_token"),
                            null);
                    return null;
                });
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_grant WHERE id=?
            """,
                                        grantId)
                                .get("status", String.class))
                .isEqualTo("ACTIVE");
        assertThat(tokens.introspect(rotated.accessToken(), RESOURCE).active()).isTrue();
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT COUNT(*) AS event_count FROM fw_auth_oauth_grant_audit_event
            WHERE grant_id=? AND operation='REVOKE_CLIENT'
            """,
                                        grantId)
                                .get("event_count", Integer.class))
                .isZero();
    }

    @Test
    void rfc7009RequiresClientAuthenticationAndTokenParameter() {
        assertThatThrownBy(
                        () ->
                                tokens.revoke(
                                        new OAuthTokenService.TokenRevocationRequest(
                                                CLIENT_ID, null, null),
                                        null))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(
                                                org.springframework.http.HttpStatus.BAD_REQUEST));
        String invalidBasic =
                "Basic "
                        + Base64.getEncoder()
                                .encodeToString(
                                        "client-a:unexpected-secret"
                                                .getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(
                        () ->
                                tokens.revoke(
                                        new OAuthTokenService.TokenRevocationRequest(
                                                CLIENT_ID, "unknown-token", null),
                                        invalidBasic))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(
                                                org.springframework.http.HttpStatus.UNAUTHORIZED));
    }

    @Test
    void rfc7009RevocationAuditFailureRollsBackGrantAndAllTokens() throws Exception {
        String code = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                code,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        UUID grantId =
                dsl.fetchOne(
                                """
            SELECT grant_id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(code))
                        .get("grant_id", UUID.class);
        connection
                .createStatement()
                .execute(
                        """
            ALTER TABLE fw_auth_oauth_grant_audit_event
            ADD CONSTRAINT ck_test_reject_oauth_client_revoke
            CHECK (operation <> 'REVOKE_CLIENT') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    transactions.execute(
                                            status -> {
                                                tokens.revoke(
                                                        new OAuthTokenService
                                                                .TokenRevocationRequest(
                                                                CLIENT_ID,
                                                                issued.refreshToken(),
                                                                "refresh_token"),
                                                        null);
                                                return null;
                                            }))
                    .isInstanceOf(org.jooq.exception.IntegrityConstraintViolationException.class);
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT status FROM fw_auth_oauth_grant WHERE id=?
                """,
                                            grantId)
                                    .get("status", String.class))
                    .isEqualTo("ACTIVE");
            assertThat(
                            dsl.fetchExists(
                                    dsl.selectOne()
                                            .from(
                                                    io.framework.auth.internal.jooq.Tables
                                                            .FW_AUTH_OAUTH_ACCESS_TOKEN)
                                            .where(
                                                    io.framework.auth.internal.jooq.Tables
                                                            .FW_AUTH_OAUTH_ACCESS_TOKEN
                                                            .GRANT_ID
                                                            .eq(grantId)
                                                            .and(
                                                                    io.framework.auth.internal.jooq
                                                                            .Tables
                                                                            .FW_AUTH_OAUTH_ACCESS_TOKEN
                                                                            .REVOKED_AT
                                                                            .isNotNull()))))
                    .isFalse();
            assertThat(
                            dsl.fetchExists(
                                    dsl.selectOne()
                                            .from(
                                                    io.framework.auth.internal.jooq.Tables
                                                            .FW_AUTH_OAUTH_REFRESH_TOKEN)
                                            .where(
                                                    io.framework.auth.internal.jooq.Tables
                                                            .FW_AUTH_OAUTH_REFRESH_TOKEN
                                                            .GRANT_ID
                                                            .eq(grantId)
                                                            .and(
                                                                    io.framework.auth.internal.jooq
                                                                            .Tables
                                                                            .FW_AUTH_OAUTH_REFRESH_TOKEN
                                                                            .REVOKED_AT
                                                                            .isNotNull()))))
                    .isFalse();
        } finally {
            connection
                    .createStatement()
                    .execute(
                            "ALTER TABLE fw_auth_oauth_grant_audit_event DROP CONSTRAINT ck_test_reject_oauth_client_revoke");
        }
    }

    @Test
    void exchangesCodeAndRotatesRefreshTokenWithoutPersistingBearerValues() throws Exception {
        String rawCode = issueAuthorizationCode();
        var first =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        UUID codeRecordId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(rawCode))
                        .get("id", UUID.class);
        UUID grantId =
                dsl.fetchOne(
                                """
            SELECT grant_id FROM fw_auth_oauth_authorization_code WHERE id=?
            """,
                                codeRecordId)
                        .get("grant_id", UUID.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_code_exchange_audit_event
            WHERE authorization_code_id=? AND grant_id=? AND client_id=?
              AND outcome='SUCCEEDED' AND reason_code='CODE_EXCHANGED'
            """,
                                        codeRecordId,
                                        grantId,
                                        CLIENT_ID)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(first.accessToken()).isNotBlank();
        assertThat(first.refreshToken()).isNotBlank();
        UUID firstRefreshTokenId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_refresh_token WHERE token_hash=?
            """,
                                hash(first.refreshToken()))
                        .get("id", UUID.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT COUNT(*) AS event_count FROM fw_auth_oauth_refresh_token_audit_event
            WHERE refresh_token_id=? AND previous_refresh_token_id IS NULL
              AND grant_id=? AND client_id=? AND human_node_id=? AND human_session_id=?
              AND operation='ISSUE' AND reason_code='AUTHORIZATION_CODE_EXCHANGE'
            """,
                                        firstRefreshTokenId,
                                        grantId,
                                        CLIENT_ID,
                                        HUMAN_ID,
                                        SESSION_ID)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(first.scope()).isEqualTo("mcp:tools");
        assertThat(first.resource()).isEqualTo(RESOURCE);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_grant_audit_event
            WHERE grant_id=? AND client_id=? AND human_node_id=? AND human_session_id=?
              AND actor_type='HUMAN' AND actor_node_id=?
              AND operation='CREATE' AND before_status IS NULL AND after_status='ACTIVE'
              AND reason_code='HUMAN_CONSENT_APPROVED'
            """,
                                        dsl.fetchOne(
                                                        """
            SELECT grant_id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                                        hash(rawCode))
                                                .get("grant_id", UUID.class),
                                        CLIENT_ID,
                                        HUMAN_ID,
                                        SESSION_ID,
                                        HUMAN_ID)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(tokens.introspect(first.accessToken(), RESOURCE).active()).isTrue();
        assertThat(tokens.introspect(first.accessToken(), "https://b.example/mcp").active())
                .isFalse();
        assertThat(
                        dsl.fetchExists(
                                dsl.selectOne()
                                        .from(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN)
                                        .where(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN
                                                        .TOKEN_HASH.eq(hash(first.accessToken())))))
                .isTrue();
        assertThat(
                        dsl.fetchExists(
                                dsl.selectOne()
                                        .from(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN)
                                        .where(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN
                                                        .TOKEN_HASH.eq(first.accessToken()))))
                .isFalse();
        var second =
                tokens.refresh(
                        new OAuthTokenService.TokenRequest(
                                "refresh_token",
                                CLIENT_ID,
                                null,
                                null,
                                null,
                                first.refreshToken(),
                                RESOURCE),
                        null);
        assertThat(second.accessToken()).isNotEqualTo(first.accessToken());
        assertThat(second.refreshToken()).isNotEqualTo(first.refreshToken());
        assertThat(
                        dsl.fetchExists(
                                dsl.selectOne()
                                        .from(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_REFRESH_TOKEN)
                                        .where(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_REFRESH_TOKEN
                                                        .TOKEN_HASH.eq(
                                                        hash(second.refreshToken())))))
                .isTrue();
        UUID secondRefreshTokenId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_refresh_token WHERE token_hash=?
            """,
                                hash(second.refreshToken()))
                        .get("id", UUID.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT COUNT(*) AS event_count FROM fw_auth_oauth_refresh_token_audit_event
            WHERE refresh_token_id=? AND previous_refresh_token_id=?
              AND grant_id=? AND client_id=? AND human_node_id=? AND human_session_id=?
              AND operation='ROTATE' AND reason_code='REFRESH_TOKEN_ROTATION'
            """,
                                        secondRefreshTokenId,
                                        firstRefreshTokenId,
                                        grantId,
                                        CLIENT_ID,
                                        HUMAN_ID,
                                        SESSION_ID)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        transactions.execute(
                status -> {
                    assertThatThrownBy(
                                    () ->
                                            tokens.refresh(
                                                    new OAuthTokenService.TokenRequest(
                                                            "refresh_token",
                                                            CLIENT_ID,
                                                            null,
                                                            null,
                                                            null,
                                                            first.refreshToken(),
                                                            RESOURCE),
                                                    null))
                            .isInstanceOf(ResponseStatusException.class);
                    return null;
                });
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_grant_audit_event
            WHERE grant_id=? AND operation='REVOKE_REFRESH_FAMILY'
              AND actor_type='SYSTEM' AND actor_system_code='OAUTH_REFRESH_SECURITY'
              AND reason_code='REFRESH_REUSE_DETECTED'
            """,
                                        grantId)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT g.status FROM fw_auth_oauth_grant g
            JOIN fw_auth_oauth_authorization_code c ON c.grant_id=g.id
            WHERE c.code_hash=?
            """,
                                        hash(rawCode))
                                .get("status", String.class))
                .isEqualTo("REVOKED");
        assertThat(tokens.introspect(second.accessToken(), RESOURCE).active()).isFalse();
    }

    @Test
    void refreshRotationAuditFailureRollsBackReplacementAndPreservesPresentedToken()
            throws Exception {
        String rawCode = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        UUID originalRefreshTokenId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_refresh_token WHERE token_hash=?
            """,
                                hash(issued.refreshToken()))
                        .get("id", UUID.class);
        dsl.execute(
                """
            ALTER TABLE fw_auth_oauth_refresh_token_audit_event
            ADD CONSTRAINT ck_test_reject_oauth_refresh_rotation
            CHECK (operation <> 'ROTATE') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    transactions.execute(
                                            status ->
                                                    tokens.refresh(
                                                            new OAuthTokenService.TokenRequest(
                                                                    "refresh_token",
                                                                    CLIENT_ID,
                                                                    null,
                                                                    null,
                                                                    null,
                                                                    issued.refreshToken(),
                                                                    RESOURCE),
                                                            null)))
                    .isInstanceOf(org.jooq.exception.DataAccessException.class);
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT consumed_at, replaced_by_id FROM fw_auth_oauth_refresh_token WHERE id=?
                """,
                                            originalRefreshTokenId)
                                    .get("consumed_at"))
                    .isNull();
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT replaced_by_id FROM fw_auth_oauth_refresh_token WHERE id=?
                """,
                                            originalRefreshTokenId)
                                    .get("replaced_by_id"))
                    .isNull();
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT COUNT(*) AS token_count FROM fw_auth_oauth_refresh_token
                WHERE grant_id=(SELECT grant_id FROM fw_auth_oauth_refresh_token WHERE id=?)
                """,
                                            originalRefreshTokenId)
                                    .get("token_count", Integer.class))
                    .isEqualTo(1);
            assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isTrue();
        } finally {
            dsl.execute(
                    "ALTER TABLE fw_auth_oauth_refresh_token_audit_event "
                            + "DROP CONSTRAINT ck_test_reject_oauth_refresh_rotation");
        }
    }

    @Test
    void rejectsWrongResourceAndWrongPkceWithoutConsumingCode() throws Exception {
        String rawCode = issueAuthorizationCode();
        assertThatThrownBy(
                        () ->
                                codeExchanges.exchange(
                                        new OAuthTokenService.TokenRequest(
                                                "authorization_code",
                                                CLIENT_ID,
                                                rawCode,
                                                REDIRECT,
                                                VERIFIER,
                                                null,
                                                "https://b.example/mcp"),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                codeExchanges.exchange(
                                        new OAuthTokenService.TokenRequest(
                                                "authorization_code",
                                                CLIENT_ID,
                                                rawCode,
                                                REDIRECT,
                                                "z".repeat(43),
                                                null,
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        UUID codeRecordId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(rawCode))
                        .get("id", UUID.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_code_exchange_audit_event
            WHERE authorization_code_id=? AND outcome='REJECTED'
              AND reason_code IN ('RESOURCE_MISMATCH','PKCE_VERIFICATION_FAILED')
            """,
                                        codeRecordId)
                                .get("event_count", Integer.class))
                .isEqualTo(2);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                        hash(rawCode))
                                .get("consumed_at"))
                .isNull();
    }

    @Test
    void codeConsumptionAndTokenIssuanceRollbackWhenSuccessAuditInsertFails() throws Exception {
        String rawCode = issueAuthorizationCode();
        UUID codeRecordId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(rawCode))
                        .get("id", UUID.class);
        UUID grantId =
                dsl.fetchOne(
                                """
            SELECT grant_id FROM fw_auth_oauth_authorization_code WHERE id=?
            """,
                                codeRecordId)
                        .get("grant_id", UUID.class);
        dsl.execute(
                """
            ALTER TABLE fw_auth_oauth_code_exchange_audit_event
            ADD CONSTRAINT ck_test_reject_oauth_success_audit
            CHECK (outcome <> 'SUCCEEDED') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    codeExchanges.exchange(
                                            new OAuthTokenService.TokenRequest(
                                                    "authorization_code",
                                                    CLIENT_ID,
                                                    rawCode,
                                                    REDIRECT,
                                                    VERIFIER,
                                                    null,
                                                    RESOURCE),
                                            null))
                    .isInstanceOf(org.jooq.exception.DataAccessException.class);
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT consumed_at FROM fw_auth_oauth_authorization_code WHERE id=?
                """,
                                            codeRecordId)
                                    .get("consumed_at"))
                    .isNull();
            assertThat(
                            dsl.fetchCount(
                                    dsl.selectFrom(
                                                    io.framework.auth.internal.jooq.Tables
                                                            .FW_AUTH_OAUTH_ACCESS_TOKEN)
                                            .where(
                                                    io.framework.auth.internal.jooq.Tables
                                                            .FW_AUTH_OAUTH_ACCESS_TOKEN
                                                            .GRANT_ID.eq(grantId))))
                    .isZero();
            assertThat(
                            dsl.fetchCount(
                                    dsl.selectFrom(
                                                    io.framework.auth.internal.jooq.Tables
                                                            .FW_AUTH_OAUTH_REFRESH_TOKEN)
                                            .where(
                                                    io.framework.auth.internal.jooq.Tables
                                                            .FW_AUTH_OAUTH_REFRESH_TOKEN
                                                            .GRANT_ID.eq(grantId))))
                    .isZero();
        } finally {
            dsl.execute(
                    "ALTER TABLE fw_auth_oauth_code_exchange_audit_event DROP CONSTRAINT ck_test_reject_oauth_success_audit");
        }
    }

    @Test
    void rejectionAuditFailureDoesNotChangeOauthRejectionSemantics() throws Exception {
        String rawCode = issueAuthorizationCode();
        dsl.execute(
                """
            ALTER TABLE fw_auth_oauth_code_exchange_audit_event
            ADD CONSTRAINT ck_test_reject_oauth_rejection_audit
            CHECK (outcome <> 'REJECTED') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    codeExchanges.exchange(
                                            new OAuthTokenService.TokenRequest(
                                                    "authorization_code",
                                                    CLIENT_ID,
                                                    rawCode,
                                                    REDIRECT,
                                                    VERIFIER,
                                                    null,
                                                    "https://wrong.example/mcp"),
                                            null))
                    .isInstanceOf(ResponseStatusException.class);
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT consumed_at FROM fw_auth_oauth_authorization_code WHERE code_hash=?
                """,
                                            hash(rawCode))
                                    .get("consumed_at"))
                    .isNull();
        } finally {
            dsl.execute(
                    "ALTER TABLE fw_auth_oauth_code_exchange_audit_event DROP CONSTRAINT ck_test_reject_oauth_rejection_audit");
        }
    }

    @Test
    void authorizationDecisionRequiresMatchingHumanSessionAndCsrfToken() throws Exception {
        var pending =
                authorizations.begin(
                        human,
                        CLIENT_ID,
                        REDIRECT,
                        RESOURCE,
                        List.of("mcp:tools"),
                        challenge(VERIFIER),
                        "S256",
                        "csrf-state");
        AuthenticatedContext otherSession =
                new AuthenticatedContext(
                        null, null, HUMAN_ID, Map.of("sessionId", UUID.randomUUID().toString()));
        assertThatThrownBy(
                        () ->
                                authorizations.decide(
                                        otherSession,
                                        pending.requestId(),
                                        pending.csrfToken(),
                                        true))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                authorizations.decide(
                                        human, pending.requestId(), "incorrect-csrf-token", true))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_pending_authorization WHERE id=?
            """,
                                        pending.requestId())
                                .get("status", String.class))
                .isEqualTo("PENDING");
        assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_grant"))).isZero();
        String redirect =
                authorizations.decide(human, pending.requestId(), pending.csrfToken(), true);
        assertThat(URI.create(redirect).getRawQuery()).contains("state=csrf-state", "code=");
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_pending_authorization WHERE id=?
            """,
                                        pending.requestId())
                                .get("status", String.class))
                .isEqualTo("APPROVED");
    }

    @Test
    void authorizationDecisionRejectsSuspendedCredentialWithoutCreatingGrantOrCode()
            throws Exception {
        var pending =
                authorizations.begin(
                        human,
                        CLIENT_ID,
                        REDIRECT,
                        RESOURCE,
                        List.of("mcp:tools"),
                        challenge(VERIFIER),
                        "S256",
                        "credential-state");
        dsl.execute(
                """
            UPDATE fw_auth_human_credential SET status='SUSPENDED' WHERE id=?
            """,
                CREDENTIAL_ID);
        assertThatThrownBy(
                        () ->
                                authorizations.decide(
                                        human, pending.requestId(), pending.csrfToken(), true))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_pending_authorization WHERE id=?
            """,
                                        pending.requestId())
                                .get("status", String.class))
                .isEqualTo("PENDING");
        assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_grant"))).isZero();
        assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_authorization_code"))).isZero();
    }

    @Test
    void humanSessionRevocationMakesPreviouslyIssuedOAuthAccessTokenInactive() throws Exception {
        String rawCode = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isTrue();
        dsl.execute(
                """
            UPDATE fw_auth_human_session SET status='REVOKED' WHERE id=?
            """,
                SESSION_ID);
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isFalse();
    }

    @Test
    void humanSessionTeardownHardRevokesBoundOAuthGrantsAndCredentials() throws Exception {
        String rawCode = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isTrue();
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_grant WHERE human_session_id=?
            """,
                                        SESSION_ID)
                                .get("status", String.class))
                .isEqualTo("ACTIVE");
        Integer revokedGrants =
                transactions.execute(status -> tokens.revokeGrantsBoundToHumanSession(SESSION_ID));
        assertThat(revokedGrants).isEqualTo(1);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_grant_audit_event
            WHERE human_session_id=? AND operation='REVOKE_SESSION'
              AND actor_type='SYSTEM' AND actor_system_code='HUMAN_SESSION_TEARDOWN'
              AND reason_code='HUMAN_SESSION_TEARDOWN'
            """,
                                        SESSION_ID)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_grant WHERE human_session_id=?
            """,
                                        SESSION_ID)
                                .get("status", String.class))
                .isEqualTo("REVOKED");
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT revoked_at IS NOT NULL AS revoked FROM fw_auth_oauth_access_token WHERE token_hash=?
            """,
                                        hash(issued.accessToken()))
                                .get("revoked", Boolean.class))
                .isTrue();
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT revoked_at IS NOT NULL AS revoked FROM fw_auth_oauth_refresh_token WHERE token_hash=?
            """,
                                        hash(issued.refreshToken()))
                                .get("revoked", Boolean.class))
                .isTrue();
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isFalse();
        assertThatThrownBy(
                        () ->
                                tokens.refresh(
                                        new OAuthTokenService.TokenRequest(
                                                "refresh_token",
                                                CLIENT_ID,
                                                null,
                                                null,
                                                null,
                                                issued.refreshToken(),
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void grantCreationRollsBackWhenLifecycleAuditInsertFails() throws Exception {
        var pending =
                authorizations.begin(
                        human,
                        CLIENT_ID,
                        REDIRECT,
                        RESOURCE,
                        List.of("mcp:tools"),
                        challenge(VERIFIER),
                        "S256",
                        "audit-failure-state");
        dsl.execute(
                """
            ALTER TABLE fw_auth_oauth_grant_audit_event
            ADD CONSTRAINT ck_test_reject_oauth_grant_create
            CHECK (operation <> 'CREATE') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    transactions.execute(
                                            status ->
                                                    authorizations.decide(
                                                            human,
                                                            pending.requestId(),
                                                            pending.csrfToken(),
                                                            true)))
                    .isInstanceOf(org.jooq.exception.DataAccessException.class);
            assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_grant"))).isZero();
            assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_authorization_code"))).isZero();
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT status FROM fw_auth_oauth_pending_authorization WHERE id=?
                """,
                                            pending.requestId())
                                    .get("status", String.class))
                    .isEqualTo("PENDING");
        } finally {
            dsl.execute(
                    "ALTER TABLE fw_auth_oauth_grant_audit_event DROP CONSTRAINT ck_test_reject_oauth_grant_create");
        }
    }

    @Test
    void refreshReuseRevocationRollsBackWhenLifecycleAuditInsertFails() throws Exception {
        String rawCode = issueAuthorizationCode();
        var first =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        var replacement =
                tokens.refresh(
                        new OAuthTokenService.TokenRequest(
                                "refresh_token",
                                CLIENT_ID,
                                null,
                                null,
                                null,
                                first.refreshToken(),
                                RESOURCE),
                        null);
        UUID grantId =
                dsl.fetchOne(
                                """
            SELECT grant_id FROM fw_auth_oauth_refresh_token WHERE token_hash=?
            """,
                                hash(replacement.refreshToken()))
                        .get("grant_id", UUID.class);
        dsl.execute(
                """
            ALTER TABLE fw_auth_oauth_grant_audit_event
            ADD CONSTRAINT ck_test_reject_oauth_refresh_revoke
            CHECK (operation <> 'REVOKE_REFRESH_FAMILY') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    transactions.execute(
                                            status ->
                                                    tokens.refresh(
                                                            new OAuthTokenService.TokenRequest(
                                                                    "refresh_token",
                                                                    CLIENT_ID,
                                                                    null,
                                                                    null,
                                                                    null,
                                                                    first.refreshToken(),
                                                                    RESOURCE),
                                                            null)))
                    .isInstanceOf(org.jooq.exception.DataAccessException.class);
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT status FROM fw_auth_oauth_grant WHERE id=?
                """,
                                            grantId)
                                    .get("status", String.class))
                    .isEqualTo("ACTIVE");
            assertThat(tokens.introspect(replacement.accessToken(), RESOURCE).active()).isTrue();
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT revoked_at IS NULL AS not_revoked FROM fw_auth_oauth_refresh_token WHERE token_hash=?
                """,
                                            hash(replacement.refreshToken()))
                                    .get("not_revoked", Boolean.class))
                    .isTrue();
        } finally {
            dsl.execute(
                    "ALTER TABLE fw_auth_oauth_grant_audit_event DROP CONSTRAINT ck_test_reject_oauth_refresh_revoke");
        }
    }

    @Test
    void sessionGrantRevocationRollsBackWhenLifecycleAuditInsertFails() throws Exception {
        String rawCode = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        dsl.execute(
                """
            ALTER TABLE fw_auth_oauth_grant_audit_event
            ADD CONSTRAINT ck_test_reject_oauth_grant_revoke
            CHECK (operation <> 'REVOKE_SESSION') NOT VALID
            """);
        try {
            assertThatThrownBy(
                            () ->
                                    transactions.execute(
                                            status ->
                                                    tokens.revokeGrantsBoundToHumanSession(
                                                            SESSION_ID)))
                    .isInstanceOf(org.jooq.exception.DataAccessException.class);
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT status FROM fw_auth_oauth_grant WHERE human_session_id=?
                """,
                                            SESSION_ID)
                                    .get("status", String.class))
                    .isEqualTo("ACTIVE");
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT revoked_at IS NULL AS not_revoked FROM fw_auth_oauth_access_token WHERE token_hash=?
                """,
                                            hash(issued.accessToken()))
                                    .get("not_revoked", Boolean.class))
                    .isTrue();
            assertThat(
                            dsl.fetchOne(
                                            """
                SELECT revoked_at IS NULL AS not_revoked FROM fw_auth_oauth_refresh_token WHERE token_hash=?
                """,
                                            hash(issued.refreshToken()))
                                    .get("not_revoked", Boolean.class))
                    .isTrue();
        } finally {
            dsl.execute(
                    "ALTER TABLE fw_auth_oauth_grant_audit_event DROP CONSTRAINT ck_test_reject_oauth_grant_revoke");
        }
    }

    @Test
    void authorizationBeginRejectsInvalidRedirectResourceScopeAndPkce() throws Exception {
        String challenge = challenge(VERIFIER);
        assertThatThrownBy(
                        () ->
                                authorizations.begin(
                                        human,
                                        CLIENT_ID,
                                        "https://evil.example/callback",
                                        RESOURCE,
                                        List.of("mcp:tools"),
                                        challenge,
                                        "S256",
                                        "state-a"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                authorizations.begin(
                                        human,
                                        CLIENT_ID,
                                        REDIRECT,
                                        "https://other.example/mcp",
                                        List.of("mcp:tools"),
                                        challenge,
                                        "S256",
                                        "state-a"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                authorizations.begin(
                                        human,
                                        CLIENT_ID,
                                        REDIRECT,
                                        RESOURCE,
                                        List.of("admin:all"),
                                        challenge,
                                        "S256",
                                        "state-a"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                authorizations.begin(
                                        human,
                                        CLIENT_ID,
                                        REDIRECT,
                                        RESOURCE,
                                        List.of("mcp:tools"),
                                        challenge,
                                        "plain",
                                        "state-a"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                authorizations.begin(
                                        human,
                                        CLIENT_ID,
                                        REDIRECT,
                                        RESOURCE,
                                        List.of("mcp:tools"),
                                        challenge,
                                        "S256",
                                        " "))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_pending_authorization"))).isZero();
        assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_grant"))).isZero();
    }

    @Test
    void authorizationDenyRedirectsWithAccessDeniedAndCreatesNoGrantOrCode() throws Exception {
        var pending =
                authorizations.begin(
                        human,
                        CLIENT_ID,
                        REDIRECT,
                        RESOURCE,
                        List.of("mcp:tools"),
                        challenge(VERIFIER),
                        "S256",
                        "deny-state");
        String redirect =
                authorizations.decide(human, pending.requestId(), pending.csrfToken(), false);
        assertThat(URI.create(redirect).getRawQuery())
                .contains("error=access_denied", "state=deny-state")
                .doesNotContain("code=");
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_pending_authorization WHERE id=?
            """,
                                        pending.requestId())
                                .get("status", String.class))
                .isEqualTo("DENIED");
        assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_grant"))).isZero();
        assertThat(dsl.fetchCount(dsl.selectFrom("fw_auth_oauth_authorization_code"))).isZero();
    }

    @Test
    void authorizationCodeRejectsReplayWrongClientWrongRedirectAndExpiry() throws Exception {
        String rawCode = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isTrue();
        assertThatThrownBy(
                        () ->
                                codeExchanges.exchange(
                                        new OAuthTokenService.TokenRequest(
                                                "authorization_code",
                                                CLIENT_ID,
                                                rawCode,
                                                REDIRECT,
                                                VERIFIER,
                                                null,
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        UUID replayedCodeId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(rawCode))
                        .get("id", UUID.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_code_exchange_audit_event
            WHERE authorization_code_id=? AND outcome='REPLAYED' AND reason_code='CODE_REPLAYED'
            """,
                                        replayedCodeId)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        String secondCode = issueAuthorizationCode();
        assertThatThrownBy(
                        () ->
                                codeExchanges.exchange(
                                        new OAuthTokenService.TokenRequest(
                                                "authorization_code",
                                                CLIENT_ID,
                                                secondCode,
                                                "https://client.example/other",
                                                VERIFIER,
                                                null,
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                codeExchanges.exchange(
                                        new OAuthTokenService.TokenRequest(
                                                "authorization_code",
                                                "missing-client",
                                                secondCode,
                                                REDIRECT,
                                                VERIFIER,
                                                null,
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        UUID secondCodeId =
                dsl.fetchOne(
                                """
            SELECT id FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                hash(secondCode))
                        .get("id", UUID.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_code_exchange_audit_event
            WHERE authorization_code_id=? AND outcome='REJECTED'
              AND reason_code='REDIRECT_URI_MISMATCH'
            """,
                                        secondCodeId)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_code_exchange_audit_event
            WHERE client_id='missing-client' AND authorization_code_id IS NULL
              AND outcome='REJECTED' AND reason_code='CLIENT_AUTHENTICATION_FAILED'
            """)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                        hash(secondCode))
                                .get("consumed_at"))
                .isNull();
        dsl.execute(
                """
            UPDATE fw_auth_oauth_authorization_code
            SET created_at=CURRENT_TIMESTAMP - INTERVAL '2 minutes',
                expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE code_hash=?
            """,
                hash(secondCode));
        assertThatThrownBy(
                        () ->
                                codeExchanges.exchange(
                                        new OAuthTokenService.TokenRequest(
                                                "authorization_code",
                                                CLIENT_ID,
                                                secondCode,
                                                REDIRECT,
                                                VERIFIER,
                                                null,
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isTrue();
    }

    @Test
    void introspectionTracksGrantClientIdentityCredentialRevisionAndTokenExpiry() throws Exception {
        assertThat(tokens.introspect("missing-token", RESOURCE).active()).isFalse();
        String grantCode = issueAuthorizationCode();
        var grantToken =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                grantCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        assertThat(tokens.introspect(grantToken.accessToken(), RESOURCE).active()).isTrue();
        assertThat(tokens.introspect(grantToken.accessToken(), RESOURCE).scope())
                .isEqualTo("mcp:tools");
        dsl.execute(
                """
            UPDATE fw_auth_oauth_grant SET status='REVOKED', revoked_at=CURRENT_TIMESTAMP
            WHERE status='ACTIVE'
            """);
        assertThat(tokens.introspect(grantToken.accessToken(), RESOURCE).active()).isFalse();
        assertThatThrownBy(
                        () ->
                                tokens.refresh(
                                        new OAuthTokenService.TokenRequest(
                                                "refresh_token",
                                                CLIENT_ID,
                                                null,
                                                null,
                                                null,
                                                grantToken.refreshToken(),
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        String clientCode = issueAuthorizationCode();
        var clientToken =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                clientCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        dsl.execute(
                """
            UPDATE fw_auth_oauth_client
            SET status='REVOKED', revoked_at=CURRENT_TIMESTAMP, revision=revision+1
            WHERE client_id=?
            """,
                CLIENT_ID);
        assertThat(tokens.introspect(clientToken.accessToken(), RESOURCE).active()).isFalse();
        dsl.execute(
                """
            UPDATE fw_auth_oauth_client
            SET status='ACTIVE', revoked_at=NULL, revision=revision+1
            WHERE client_id=?
            """,
                CLIENT_ID);
        String identityCode = issueAuthorizationCode();
        var identityToken =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                identityCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        dsl.execute("UPDATE fw_node SET status='DISABLED' WHERE id=?", HUMAN_ID);
        assertThat(tokens.introspect(identityToken.accessToken(), RESOURCE).active()).isFalse();
        dsl.execute("UPDATE fw_node SET status='ACTIVE' WHERE id=?", HUMAN_ID);
        String credentialCode = issueAuthorizationCode();
        var credentialToken =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                credentialCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        dsl.execute(
                """
            UPDATE fw_auth_human_credential SET status='REVOKED' WHERE id=?
            """,
                CREDENTIAL_ID);
        assertThat(tokens.introspect(credentialToken.accessToken(), RESOURCE).active()).isFalse();
        assertThatThrownBy(
                        () ->
                                tokens.refresh(
                                        new OAuthTokenService.TokenRequest(
                                                "refresh_token",
                                                CLIENT_ID,
                                                null,
                                                null,
                                                null,
                                                credentialToken.refreshToken(),
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_oauth_refresh_token WHERE token_hash=?
            """,
                                        hash(credentialToken.refreshToken()))
                                .get("consumed_at"))
                .isNull();
        dsl.execute(
                """
            UPDATE fw_auth_human_credential SET status='ACTIVE' WHERE id=?
            """,
                CREDENTIAL_ID);
        String revisionCode = issueAuthorizationCode();
        var revisionToken =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                revisionCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        dsl.execute("UPDATE fw_node SET revision=revision+1 WHERE id=?", HUMAN_ID);
        assertThat(tokens.introspect(revisionToken.accessToken(), RESOURCE).active()).isFalse();
        assertThatThrownBy(
                        () ->
                                tokens.refresh(
                                        new OAuthTokenService.TokenRequest(
                                                "refresh_token",
                                                CLIENT_ID,
                                                null,
                                                null,
                                                null,
                                                revisionToken.refreshToken(),
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_oauth_refresh_token WHERE token_hash=?
            """,
                                        hash(revisionToken.refreshToken()))
                                .get("consumed_at"))
                .isNull();
        dsl.execute(
                """
            UPDATE fw_auth_human_session SET identity_revision=2 WHERE id=?
            """,
                SESSION_ID);
        String expiryCode = issueAuthorizationCode();
        var expiryToken =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                expiryCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        dsl.execute(
                """
            UPDATE fw_auth_oauth_access_token
            SET created_at=CURRENT_TIMESTAMP - INTERVAL '10 minutes',
                expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
            WHERE token_hash=?
            """,
                hash(expiryToken.accessToken()));
        assertThat(tokens.introspect(expiryToken.accessToken(), RESOURCE).active()).isFalse();
        assertThat(
                        dsl.fetchExists(
                                dsl.selectOne()
                                        .from(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN)
                                        .where(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_OAUTH_ACCESS_TOKEN
                                                        .TOKEN_HASH.eq(expiryToken.accessToken()))))
                .isFalse();
    }

    @Test
    void authorizationCodeExchangeRejectsSuspendedCredentialWithoutConsumingCode()
            throws Exception {
        String rawCode = issueAuthorizationCode();
        dsl.execute(
                """
            UPDATE fw_auth_human_credential SET status='SUSPENDED' WHERE id=?
            """,
                CREDENTIAL_ID);
        assertThatThrownBy(
                        () ->
                                codeExchanges.exchange(
                                        new OAuthTokenService.TokenRequest(
                                                "authorization_code",
                                                CLIENT_ID,
                                                rawCode,
                                                REDIRECT,
                                                VERIFIER,
                                                null,
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT consumed_at FROM fw_auth_oauth_authorization_code WHERE code_hash=?
            """,
                                        hash(rawCode))
                                .get("consumed_at"))
                .isNull();
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT COUNT(*) AS event_count FROM fw_auth_oauth_code_exchange_audit_event
            WHERE client_id=? AND outcome='REJECTED' AND reason_code='GRANT_OR_SESSION_INACTIVE'
            """,
                                        CLIENT_ID)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(
                        dsl.fetchCount(
                                dsl.selectFrom(
                                        io.framework.auth.internal.jooq.Tables
                                                .FW_AUTH_OAUTH_ACCESS_TOKEN)))
                .isZero();
    }

    @Test
    void expiredRefreshTokenCannotRotateAndReuseStillRevokesFamily() throws Exception {
        String rawCode = issueAuthorizationCode();
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        dsl.execute(
                """
            UPDATE fw_auth_oauth_refresh_token
            SET created_at=CURRENT_TIMESTAMP - INTERVAL '40 days',
                expires_at=CURRENT_TIMESTAMP - INTERVAL '1 day'
            WHERE token_hash=?
            """,
                hash(issued.refreshToken()));
        assertThatThrownBy(
                        () ->
                                tokens.refresh(
                                        new OAuthTokenService.TokenRequest(
                                                "refresh_token",
                                                CLIENT_ID,
                                                null,
                                                null,
                                                null,
                                                issued.refreshToken(),
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        String activeCode = issueAuthorizationCode();
        var active =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                CLIENT_ID,
                                activeCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        null);
        var rotated =
                tokens.refresh(
                        new OAuthTokenService.TokenRequest(
                                "refresh_token",
                                CLIENT_ID,
                                null,
                                null,
                                null,
                                active.refreshToken(),
                                RESOURCE),
                        null);
        assertThat(rotated.refreshToken()).isNotEqualTo(active.refreshToken());
        assertThatThrownBy(
                        () ->
                                tokens.refresh(
                                        new OAuthTokenService.TokenRequest(
                                                "refresh_token",
                                                CLIENT_ID,
                                                null,
                                                null,
                                                null,
                                                active.refreshToken(),
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(tokens.introspect(rotated.accessToken(), RESOURCE).active()).isFalse();
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT status FROM fw_auth_oauth_grant g
            JOIN fw_auth_oauth_refresh_token r ON r.grant_id=g.id
            WHERE r.token_hash=?
            """,
                                        hash(rotated.refreshToken()))
                                .get("status", String.class))
                .isEqualTo("REVOKED");
    }

    @Test
    void confidentialClientRegistrationRequiresBasicAuthForCodeExchange() throws Exception {
        var confidential =
                clients.create(
                        human,
                        new OAuthClientDtos.CreateRequest(
                                "Confidential Client",
                                "CONFIDENTIAL",
                                List.of(REDIRECT),
                                List.of("mcp:tools"),
                                List.of(RESOURCE)));
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_client_audit_event
            WHERE client_record_id=? AND client_id=? AND actor_node_id=?
              AND operation='CREATE' AND reason_code='ADMIN_CREATED'
              AND before_revision IS NULL AND after_revision=1
            """,
                                        confidential.id(),
                                        confidential.clientId(),
                                        HUMAN_ID)
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        assertThat(confidential.clientSecret()).startsWith("fws_oauth_");
        assertThat(confidential.tokenEndpointAuthMethod()).isEqualTo("client_secret_basic");
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT client_secret_hash FROM fw_auth_oauth_client WHERE client_id=?
            """,
                                        confidential.clientId())
                                .get("client_secret_hash", String.class))
                .isNotEqualTo(confidential.clientSecret())
                .isEqualTo(hash(confidential.clientSecret()));
        var publicClient =
                clients.create(
                        human,
                        new OAuthClientDtos.CreateRequest(
                                "Public Client",
                                "PUBLIC",
                                List.of(REDIRECT),
                                List.of("mcp:tools"),
                                List.of(RESOURCE)));
        assertThat(publicClient.clientSecret()).isNull();
        assertThat(publicClient.tokenEndpointAuthMethod()).isEqualTo("none");
        AuthenticatedContext humanForClient = human;
        var pending =
                authorizations.begin(
                        humanForClient,
                        confidential.clientId(),
                        REDIRECT,
                        RESOURCE,
                        List.of("mcp:tools"),
                        challenge(VERIFIER),
                        "S256",
                        "conf-state");
        String redirect =
                authorizations.decide(
                        humanForClient, pending.requestId(), pending.csrfToken(), true);
        String rawCode = codeFromRedirect(redirect);
        assertThatThrownBy(
                        () ->
                                codeExchanges.exchange(
                                        new OAuthTokenService.TokenRequest(
                                                "authorization_code",
                                                confidential.clientId(),
                                                rawCode,
                                                REDIRECT,
                                                VERIFIER,
                                                null,
                                                RESOURCE),
                                        null))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(
                        dsl.fetchOne(
                                        """
            SELECT count(*) AS event_count FROM fw_auth_oauth_code_exchange_audit_event
            WHERE client_id=? AND authorization_code_id IS NULL
              AND outcome='REJECTED' AND reason_code='CLIENT_AUTHENTICATION_FAILED'
            """,
                                        confidential.clientId())
                                .get("event_count", Integer.class))
                .isEqualTo(1);
        String basic =
                "Basic "
                        + Base64.getEncoder()
                                .encodeToString(
                                        (confidential.clientId()
                                                        + ":"
                                                        + confidential.clientSecret())
                                                .getBytes(StandardCharsets.UTF_8));
        var issued =
                codeExchanges.exchange(
                        new OAuthTokenService.TokenRequest(
                                "authorization_code",
                                confidential.clientId(),
                                rawCode,
                                REDIRECT,
                                VERIFIER,
                                null,
                                RESOURCE),
                        basic);
        assertThat(issued.accessToken()).isNotBlank();
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).active()).isTrue();
        assertThat(tokens.introspect(issued.accessToken(), RESOURCE).clientId())
                .isEqualTo(confidential.clientId());
    }

    private String issueAuthorizationCode() throws Exception {
        var pending =
                authorizations.begin(
                        human,
                        CLIENT_ID,
                        REDIRECT,
                        RESOURCE,
                        List.of("mcp:tools"),
                        challenge(VERIFIER),
                        "S256",
                        "test-state");
        String redirect =
                authorizations.decide(human, pending.requestId(), pending.csrfToken(), true);
        return codeFromRedirect(redirect);
    }

    private static String codeFromRedirect(String redirect) {
        String query = URI.create(redirect).getRawQuery();
        for (String part : query.split("&")) {
            String[] pair = part.split("=", 2);
            if (pair.length == 2 && "code".equals(pair[0]))
                return URLDecoder.decode(pair[1], StandardCharsets.UTF_8);
        }
        throw new AssertionError("OAuth approval redirect did not contain an authorization code");
    }

    private void executeMigration(String file) throws Exception {
        try (var input = new ClassPathResource("db/migration/" + file).getInputStream();
                var statement = connection.createStatement()) {
            statement.execute(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static String challenge(String verifier) throws Exception {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        MessageDigest.getInstance("SHA-256")
                                .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
    }

    private static String hash(String value) throws Exception {
        return HexFormat.of()
                .formatHex(
                        MessageDigest.getInstance("SHA-256")
                                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static OAuthTokenService createTokenService(
            DSLContext dsl,
            OAuthClientService clients,
            ObjectMapper mapper,
            OAuthAuthorizationCodeAuditRepository codeAudit,
            OAuthGrantAuditRepository grantAudit,
            OAuthRefreshTokenAuditRepository refreshAudit) {
        OAuthTokenEvents events = new OAuthTokenEvents();
        return new OAuthTokenService(
                dsl,
                clients,
                mapper,
                codeAudit,
                refreshAudit,
                grantAudit,
                new OAuthTokenIntrospectionService(dsl, mapper),
                new OAuthGrantLifecycleService(dsl, grantAudit, refreshAudit, events),
                new OAuthTokenIssuer(dsl, mapper),
                events);
    }
}
