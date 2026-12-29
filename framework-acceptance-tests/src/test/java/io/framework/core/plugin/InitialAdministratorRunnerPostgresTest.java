package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.security.AuthenticationProvisioning;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.InitialPlatformAdministratorProvisioner;
import io.framework.core.node.NodeRelationService;
import io.framework.core.node.PlatformBootstrap;
import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Exercises the proxied ApplicationRunner entry without adding a transaction in the test. */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class InitialAdministratorRunnerPostgresTest {
    private static final String DATABASE = "framework_initial_admin_runner_test";
    private static final String IDENTIFIER = "runner-admin@example.test";

    @BeforeAll
    static void prepare() {
        LocalPostgresSupport.recreateDatabase(DATABASE);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> LocalPostgresSupport.jdbcUrl(DATABASE));
        properties.add("spring.datasource.username", () -> LocalPostgresSupport.USER);
        properties.add("spring.datasource.password", () -> LocalPostgresSupport.PASSWORD);
        properties.add(
                "framework.auth.service-token-signing-secret",
                () -> "runner-test-only-signing-key-at-least-32-bytes");
        properties.add("framework.auth.gate-audience-uri", () -> "https://framework.test/gate");
        properties.add("framework.auth.initial-administrator.enabled", () -> "false");
    }

    @Autowired AutowireCapableBeanFactory factory;
    @Autowired DSLContext dsl;
    @Autowired Clock clock;
    @Autowired ObjectMapper mapper;
    @Autowired AuthenticationProvisioning authentication;
    @Autowired NodeRelationService relations;
    @Autowired JdbcTemplate jdbc;

    @Test
    void runnerRollsBackIdentityAndCredentialOnFailureThenRetriesAndCommitsExactlyOnce()
            throws Exception {
        AtomicReference<UUID> failedIdentity = new AtomicReference<>();
        AtomicBoolean transactionActive = new AtomicBoolean();
        AuthenticationProvisioning failing = mock(AuthenticationProvisioning.class);
        doAnswer(
                        invocation -> {
                            transactionActive.set(
                                    TransactionSynchronizationManager.isActualTransactionActive());
                            UUID identity =
                                    authentication.createInitialHuman(
                                            invocation.getArgument(0),
                                            invocation.getArgument(1),
                                            invocation.getArgument(2));
                            failedIdentity.set(identity);
                            throw new IllegalStateException(
                                    "Injected failure after credential creation");
                        })
                .when(failing)
                .createInitialHuman(anyString(), anyString(), anyString());

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        ApplicationRunner broken = runner(failing, "failingInitialAdministratorRunner");
        assertThatThrownBy(() -> broken.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Injected failure after credential creation");

        assertThat(transactionActive).isTrue();
        assertThat(failedIdentity.get()).isNotNull();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_node WHERE id=?",
                                Integer.class,
                                failedIdentity.get()))
                .isZero();
        assertThat(credentialCount()).isZero();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT COUNT(*) FROM fw_auth_human_credential_audit_event WHERE human_node_id=?",
                                Integer.class,
                                failedIdentity.get()))
                .isZero();
        assertThat(bootstrapStatus()).isEqualTo("PENDING");

        ApplicationRunner retry = runner(authentication, "retryInitialAdministratorRunner");
        retry.run(null);
        assertThat(bootstrapStatus()).isEqualTo("COMPLETED");
        assertThat(credentialCount()).isEqualTo(1);
        assertThat(
                        jdbc.queryForObject(
                                """
            SELECT COUNT(*) FROM fw_node_relation r JOIN fw_platform_bootstrap_state b ON r.source_node_id=b.human_node_id
            WHERE b.state_key='INITIAL_ADMINISTRATOR' AND r.target_node_id=? AND r.relation_type='AUTH.MEMBER_OF'
                AND r.status='ACTIVE'
            """,
                                Integer.class,
                                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID))
                .isEqualTo(1);
        assertThatThrownBy(() -> retry.run(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already completed");
        assertThat(credentialCount()).isEqualTo(1);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    private ApplicationRunner runner(AuthenticationProvisioning provisioning, String beanName) {
        var target =
                new InitialPlatformAdministratorProvisioner(
                        dsl,
                        clock,
                        provisioning,
                        relations,
                        mapper,
                        "Runner administrator",
                        IDENTIFIER,
                        "runner-test-password-123");
        return (ApplicationRunner) factory.initializeBean(target, beanName);
    }

    private int credentialCount() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM fw_auth_human_credential WHERE normalized_identifier=?",
                Integer.class,
                IDENTIFIER);
    }

    private String bootstrapStatus() {
        return jdbc.queryForObject(
                "SELECT status FROM fw_platform_bootstrap_state WHERE state_key='INITIAL_ADMINISTRATOR'",
                String.class);
    }
}
