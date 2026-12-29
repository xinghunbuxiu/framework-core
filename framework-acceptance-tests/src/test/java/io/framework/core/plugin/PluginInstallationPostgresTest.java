package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.PlatformBootstrap;
import io.framework.testing.PostgresTestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class PluginInstallationPostgresTest {
    private static final String PLUGIN_ID = "org.example.lifecycle";
    private static final String VERSION = "1.2.3";
    private static final String SHA256 = "a".repeat(64);
    private static final String ARTIFACT_KEY = SHA256 + ".jar";

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_plugin_installation");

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

    @Autowired PluginInstallationService installations;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        jdbc.update("DELETE FROM fw_plugin_installation WHERE plugin_id=?", PLUGIN_ID);
    }

    @Test
    void lifecycleRequiresEveryExplicitTransition() {
        var staged = installations.registerStaged(PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY);
        assertThat(staged.status()).isEqualTo("STAGED");
        assertThat(staged.revision()).isEqualTo(1L);

        var provisioned = installations.transition(PLUGIN_ID, "PROVISIONED", staged.revision());
        var started = installations.transition(PLUGIN_ID, "STARTED", provisioned.revision());
        var active = installations.transition(PLUGIN_ID, "ACTIVE", started.revision());

        assertThat(active.status()).isEqualTo("ACTIVE");
        assertThat(active.revision()).isEqualTo(4L);
        assertThat(active.installedAt()).isNotNull();
    }

    @Test
    void activeInstallationMustPassThroughDisablingBeforeDisabled() {
        var staged = installations.registerStaged(PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY);
        var provisioned = installations.transition(PLUGIN_ID, "PROVISIONED", staged.revision());
        var started = installations.transition(PLUGIN_ID, "STARTED", provisioned.revision());
        var active = installations.transition(PLUGIN_ID, "ACTIVE", started.revision());

        assertThatThrownBy(() -> installations.transition(PLUGIN_ID, "DISABLED", active.revision()))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class);

        var disabling = installations.transition(PLUGIN_ID, "DISABLING", active.revision());
        var disabled = installations.transition(PLUGIN_ID, "DISABLED", disabling.revision());
        assertThat(disabled.status()).isEqualTo("DISABLED");
    }

    @Test
    void illegalTransitionDoesNotChangePersistentState() {
        var staged = installations.registerStaged(PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY);

        assertThatThrownBy(() -> installations.transition(PLUGIN_ID, "ACTIVE", staged.revision()))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class)
                .hasMessageContaining("Illegal plugin installation transition");

        var unchanged = installations.findRequired(PLUGIN_ID);
        assertThat(unchanged.status()).isEqualTo("STAGED");
        assertThat(unchanged.revision()).isEqualTo(staged.revision());
    }

    @Test
    void staleRevisionCannotOverwriteConcurrentLifecycleChange() {
        var staged = installations.registerStaged(PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY);
        installations.transition(PLUGIN_ID, "PROVISIONED", staged.revision());

        assertThatThrownBy(() -> installations.transition(PLUGIN_ID, "FAILED", staged.revision()))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class)
                .hasMessageContaining("revision conflict");

        assertThat(installations.findRequired(PLUGIN_ID).status()).isEqualTo("PROVISIONED");
    }

    @Test
    void failureRequiresStableCodeAndCanOnlyBeEnteredFromAllowedStates() {
        var staged = installations.registerStaged(PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY);

        assertThatThrownBy(() -> installations.fail(PLUGIN_ID, "bad code", staged.revision()))
                .isInstanceOf(IllegalArgumentException.class);

        var failed = installations.fail(PLUGIN_ID, "PROVIDER_START_FAILED", staged.revision());
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.failureCode()).isEqualTo("PROVIDER_START_FAILED");

        assertThatThrownBy(() -> installations.transition(PLUGIN_ID, "ACTIVE", failed.revision()))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class);
    }

    @Test
    void registrationRejectsNonContentAddressedArtifacts() {
        assertThatThrownBy(
                        () ->
                                installations.registerStaged(
                                        PLUGIN_ID, VERSION, SHA256, "plugin.jar"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("match the installation SHA-256");
    }

    @Test
    void artifactKeyMustUseTheExactInstallationDigest() {
        assertThatThrownBy(
                        () ->
                                installations.registerStaged(
                                        PLUGIN_ID, VERSION, SHA256, "b".repeat(64) + ".jar"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("match the installation SHA-256");
    }

    @Test
    void duplicatePluginRegistrationIsRejected() {
        installations.registerStaged(PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY);

        assertThatThrownBy(
                        () ->
                                installations.registerStaged(
                                        PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class);
    }

    @Test
    void uninstallingInstallationCanBeRestagedForReinstall() {
        var staged = installations.registerStaged(PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY);
        var uninstalling = installations.transition(PLUGIN_ID, "UNINSTALLING", staged.revision());
        assertThat(uninstalling.status()).isEqualTo("UNINSTALLING");

        String nextSha = "b".repeat(64);
        var restaged = installations.registerStaged(PLUGIN_ID, "1.2.4", nextSha, nextSha + ".jar");
        assertThat(restaged.status()).isEqualTo("STAGED");
        assertThat(restaged.pluginVersion()).isEqualTo("1.2.4");
        assertThat(restaged.artifactSha256()).isEqualTo(nextSha);
        assertThat(restaged.revision()).isEqualTo(uninstalling.revision() + 1);
        assertThat(restaged.failureCode()).isNull();
        assertThat(restaged.installedAt()).isNull();

        assertThatThrownBy(
                        () ->
                                installations.restageFromUninstalling(
                                        PLUGIN_ID, VERSION, SHA256, ARTIFACT_KEY))
                .isInstanceOf(PluginInstallationService.PluginInstallationConflictException.class)
                .hasMessageContaining("Only UNINSTALLING");
    }
}
