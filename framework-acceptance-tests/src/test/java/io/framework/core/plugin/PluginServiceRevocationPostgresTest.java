package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.plugin.PluginContext;
import io.framework.api.plugin.PluginManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.node.AuthRoleRelationStore;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.PlatformBootstrap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A committed database revocation must affect cached references, not only the next lookup. */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PluginServiceRevocationPostgresTest {
    private static final String DATABASE = "framework_cached_service_grant_test";
    private static final String SERVICE = "company.reference-service";
    private static final String VERSION = "1.0.0";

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
                () -> "cached-grant-test-signing-secret-at-least-32-bytes");
        properties.add("framework.auth.gate-audience-uri", () -> "https://framework.test/gate");
    }

    @Autowired NodeService nodes;
    @Autowired AuthRoleRelationStore roles;
    @Autowired PluginInstallationService installations;
    @Autowired PluginServiceRegistry registry;
    @Autowired PluginServiceGrantService grants;
    @Autowired PluginServiceAccessService access;

    @Test
    void committedRevocationBlocksOnlyThatConsumerAndRegrantRestoresItsExactVersion() {
        var pending =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.HUMAN_IDENTITY_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Grant test administrator",
                                null));
        var administrator = nodes.activatePending(pending.id(), pending.revision());
        roles.createMembership(
                administrator.id(),
                PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                administrator.id(),
                null);
        var actor = new AuthenticatedContext(null, null, administrator.id(), Map.of());
        registry.register(
                SERVICE,
                VERSION,
                PluginContext.class,
                new PluginContext() {
                    @Override
                    public <T> T service(String id, Class<T> type) {
                        return null;
                    }

                    @Override
                    public Map<String, String> configuration() {
                        return Map.of("result", "invoked");
                    }
                });
        String hash = "a".repeat(64);
        installations.registerStaged("company.first", VERSION, hash, hash + ".jar");
        installations.registerStaged("company.second", VERSION, hash, hash + ".jar");
        var firstGrant = grants.grant("company.first", SERVICE, VERSION, actor);
        grants.grant("company.second", SERVICE, VERSION, actor);
        PluginContext first =
                access.resolve(
                        "company.first", manifest("company.first"), SERVICE, PluginContext.class);
        PluginContext second =
                access.resolve(
                        "company.second", manifest("company.second"), SERVICE, PluginContext.class);
        assertThat(first.configuration()).containsEntry("result", "invoked");
        var revoked = grants.revoke("company.first", SERVICE, firstGrant.revision(), actor);
        assertThatThrownBy(first::configuration)
                .isInstanceOf(PluginServiceAccessService.PluginServiceAccessDeniedException.class);
        assertThat(second.configuration()).containsEntry("result", "invoked");
        grants.regrant("company.first", SERVICE, VERSION, revoked.revision(), actor);
        assertThat(first.configuration()).containsEntry("result", "invoked");
        registry.unregister(SERVICE, VERSION);
        assertThatThrownBy(first::configuration).isInstanceOf(IllegalStateException.class);
    }

    private PluginManifest manifest(String plugin) {
        return new PluginManifest(
                2,
                plugin,
                VERSION,
                new PluginManifest.ApiVersionRange("0.1.0-SNAPSHOT", "1.0.0"),
                List.of(),
                List.of(new PluginManifest.ServiceRequirement(SERVICE, VERSION)),
                List.of());
    }
}
