package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.app.AppScope;
import io.framework.api.app.CallerApp;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.human.HumanTokenService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.authorization.AppPrincipalGuard;
import io.framework.core.node.AppRegistryService;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeAttrService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.secret.SecretCenterService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

/** Real modular assembly and typed identity queries against a dedicated disposable database. */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ModuleBoundaryPostgresTest {
    private static final String DATABASE = "framework_module_boundary_test";

    @BeforeAll
    static void prepareDatabase() {
        LocalPostgresSupport.recreateDatabase(DATABASE);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> LocalPostgresSupport.jdbcUrl(DATABASE));
        registry.add("spring.datasource.username", () -> LocalPostgresSupport.USER);
        registry.add("spring.datasource.password", () -> LocalPostgresSupport.PASSWORD);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "module-boundary-test-only-signing-key-at-least-32-bytes");
        registry.add("framework.auth.gate-audience-uri", () -> "https://framework.test/gate");
    }

    @Autowired PlatformBootstrap bootstrap;
    @Autowired AppRegistryService apps;
    @Autowired AppPrincipalGuard principals;
    @Autowired HumanIdentityService humans;
    @Autowired HumanTokenService humanTokens;
    @Autowired AuthRoleRelationStore roles;
    @Autowired NodeAttrService attributes;
    @Autowired SecretCenterService secrets;
    @Autowired PluginServiceCatalog hosts;

    @Test
    void appIdentityHumanSessionAndPrivateSecretsKeepTheirBoundariesAcrossModules() {
        bootstrap.initialize();
        var registration =
                apps.register("module.test.app", "Module App", "Instance", "Identity", null);
        assertThat(
                        principals
                                .validate(
                                        registration.instanceNodeId(),
                                        registration.identityNodeId())
                                .appNodeId())
                .isEqualTo(registration.appNodeId());

        String identifier = "module-admin-" + UUID.randomUUID();
        String password = "module-test-password-123";
        var created = humans.create("Module administrator", identifier, password);
        var token = humanTokens.issue(humans.authenticatePassword(identifier, password));
        assertThat(humanTokens.validate(token.accessToken()).humanNodeId())
                .isEqualTo(created.humanIdentityNodeId());
        var refreshed = humanTokens.refresh(token.refreshToken());
        assertThat(humanTokens.validate(refreshed.accessToken()).humanNodeId())
                .isEqualTo(created.humanIdentityNodeId());

        roles.createMembership(
                created.humanIdentityNodeId(),
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                created.humanIdentityNodeId(),
                null);
        var administrator =
                new AuthenticatedContext(null, null, created.humanIdentityNodeId(), Map.of());
        secrets.register(
                "secret:module-boundary",
                "OTHER",
                "MANAGED",
                "managed://secret:module-boundary",
                "module.test.app",
                null,
                administrator);
        secrets.putMaterial("secret:module-boundary", "module-private-material", administrator);

        AppScope.enter(new CallerApp(registration.appNodeId(), "module.test.app"));
        try {
            assertThat(secrets.resolvePlaintextForOwner("secret:module-boundary", null))
                    .isEqualTo("module-private-material");
            assertThatThrownBy(
                            () ->
                                    secrets.resolvePlaintextForOwner(
                                            "secret:module-boundary", "other.app"))
                    .isInstanceOf(ResponseStatusException.class)
                    .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        } finally {
            AppScope.clear();
        }
        long version = attributes.get(registration.appNodeId()).version();
        assertThatThrownBy(() -> attributes.clear(registration.appNodeId(), version))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(hosts.ownedBy("io.framework.storage")).isEmpty();
        assertThat(hosts.ownedBy("io.framework.integration")).isEmpty();
    }
}
