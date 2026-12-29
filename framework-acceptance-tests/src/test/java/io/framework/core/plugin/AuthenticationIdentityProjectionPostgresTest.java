package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.*;

import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.human.HumanTokenService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.PlatformBootstrap;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AuthenticationIdentityProjectionPostgresTest {
    private static final String DATABASE = "framework_auth_projection_test";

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
                () -> "projection-test-only-signing-key-at-least-32-bytes");
        properties.add("framework.auth.gate-audience-uri", () -> "https://framework.test/gate");
    }

    @Autowired DataSource dataSource;
    @Autowired PlatformBootstrap bootstrap;
    @Autowired HumanIdentityService identities;
    @Autowired HumanTokenService tokens;
    @Autowired JdbcTemplate jdbc;

    @Test
    void locksTheActualIdentityAndRejectsPreviouslyIssuedTokensAfterPlatformDisable()
            throws Exception {
        bootstrap.initialize();
        var created =
                identities.create(
                        "Projection user", "projection-user", "projection-test-password-123");
        var issued =
                tokens.issue(
                        identities.authenticatePassword(
                                "projection-user", "projection-test-password-123"));
        assertThat(tokens.validate(issued.accessToken()).humanNodeId())
                .isEqualTo(created.humanIdentityNodeId());
        try (var owner = dataSource.getConnection();
                var contender = dataSource.getConnection()) {
            owner.setAutoCommit(false);
            try (var lock =
                    owner.prepareStatement(
                            "SELECT id FROM fw_identity_state WHERE id = ? FOR UPDATE")) {
                lock.setObject(1, created.humanIdentityNodeId());
                try (var rows = lock.executeQuery()) {
                    assertThat(rows.next()).isTrue();
                }
            }
            try (var timeout = contender.createStatement()) {
                timeout.execute("SET lock_timeout='250ms'");
            }
            try (var mutation =
                    contender.prepareStatement(
                            "UPDATE fw_node SET revision=revision+1 WHERE id=?")) {
                mutation.setObject(1, created.humanIdentityNodeId());
                assertThatThrownBy(mutation::executeUpdate)
                        .isInstanceOf(SQLException.class)
                        .satisfies(
                                failure ->
                                        assertThat(((SQLException) failure).getSQLState())
                                                .isEqualTo("55P03"));
            }
            owner.rollback();
        }
        jdbc.update(
                "UPDATE fw_node SET status='DISABLED', revision=revision+1 WHERE id=?",
                created.humanIdentityNodeId());
        assertThatThrownBy(() -> tokens.validate(issued.accessToken()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        failure ->
                                assertThat(
                                                ((ResponseStatusException) failure)
                                                        .getStatusCode()
                                                        .value())
                                        .isEqualTo(401));
    }
}
