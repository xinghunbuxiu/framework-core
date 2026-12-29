package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.CallerApps;
import io.framework.api.security.FrameworkBuiltInServices;
import io.framework.api.security.FrameworkServiceCredentialFile;
import io.framework.auth.internal.human.HumanIdentityService;
import io.framework.auth.internal.service.ServiceCredentialService;
import io.framework.auth.internal.service.ServiceTokenService;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.jooq.Tables;
import io.framework.core.plugin.LocalPostgresSupport;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 使用真实 PostgreSQL 验证内置 MCP 身份、凭据文件和重启幂等边界。 */
@SpringBootTest(classes = FrameworkCoreApplication.class)
@EnabledIf("io.framework.core.plugin.LocalPostgresSupport#available")
class FrameworkMcpBuiltInServicePostgresTest {
    private static final String DB = "framework_builtin_mcp";

    @BeforeAll
    static void prepareDatabase() {
        LocalPostgresSupport.recreateDatabase(DB);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> LocalPostgresSupport.jdbcUrl(DB));
        registry.add("spring.datasource.username", () -> LocalPostgresSupport.USER);
        registry.add("spring.datasource.password", () -> LocalPostgresSupport.PASSWORD);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add(
                "framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
    }

    @TempDir Path directory;

    @Autowired io.framework.api.security.AuthenticationProvisioning authenticationProvisioning;
    @Autowired DSLContext dsl;
    @Autowired HumanIdentityService humans;
    @Autowired NodeRelationService relations;
    @Autowired AppRegistryService apps;
    @Autowired NodeAttrRepository attributes;
    @Autowired ServiceCredentialService credentials;
    @Autowired ServiceTokenService tokens;
    @Autowired ObjectMapper mapper;

    @Test
    void provisionsOnceUsesInitialAdministratorAndFailsClosedWhenSecretFileIsLost()
            throws Exception {
        var administrator =
                humans.create(
                        "Built-in MCP Administrator",
                        "builtin-mcp-admin@example.test",
                        "a-strong-password-123");
        relations.createPlatformManaged(
                new NodeRelationDtos.CreateRequest(
                        administrator.humanIdentityNodeId(),
                        NodeCodes.AUTH_MEMBER_OF,
                        PlatformBootstrap.PLATFORM_ADMINISTRATOR_ROLE_ID,
                        PlatformBootstrap.PLATFORM_NODE_ID,
                        null,
                        null,
                        mapper.createObjectNode()));
        dsl.update(Tables.FW_PLATFORM_BOOTSTRAP_STATE)
                .set(Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS, PlatformBootstrapState.COMPLETED)
                .set(
                        Tables.FW_PLATFORM_BOOTSTRAP_STATE.HUMAN_NODE_ID,
                        administrator.humanIdentityNodeId())
                .set(Tables.FW_PLATFORM_BOOTSTRAP_STATE.COMPLETED_AT, OffsetDateTime.now())
                .where(
                        Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATE_KEY.eq(
                                PlatformBootstrapState.INITIAL_ADMINISTRATOR))
                .execute();

        Path credentialFile =
                directory.resolve("framework-mcp-service.properties").toAbsolutePath();
        FrameworkMcpBuiltInServiceProvisioner provisioner =
                new FrameworkMcpBuiltInServiceProvisioner(
                        dsl, apps, authenticationProvisioning, credentialFile.toString());

        provisioner.run(new DefaultApplicationArguments());
        provisioner.run(new DefaultApplicationArguments());

        var storedAttributes =
                attributes.find(FrameworkBuiltInServices.MCP_APP_NODE_ID).orElseThrow();
        assertThat(storedAttributes.attributes().path(AppAttributes.APP_CODE).asText())
                .isEqualTo(FrameworkBuiltInServices.MCP_APP_CODE);
        assertThat(storedAttributes.attributes().path(AppAttributes.KIND).asText())
                .isEqualTo(AppKind.PLATFORM_SERVICE.code());
        assertThat(apps.list(0, 200).items())
                .extracting(NodeDtos.NodeView::id)
                .doesNotContain(FrameworkBuiltInServices.MCP_APP_NODE_ID);

        FrameworkServiceCredentialFile.Credential material =
                FrameworkServiceCredentialFile.read(credentialFile);
        var serviceToken = tokens.issue(material.clientId(), material.clientSecret());
        var context = tokens.validate("Bearer " + serviceToken.accessToken());
        assertThat(CallerApps.require(context).appNodeId())
                .isEqualTo(FrameworkBuiltInServices.MCP_APP_NODE_ID);
        assertThat(
                        dsl.fetchCount(
                                io.framework.auth.internal.jooq.Tables.FW_AUTH_CLIENT_CREDENTIAL,
                                io.framework.auth.internal.jooq.Tables.FW_AUTH_CLIENT_CREDENTIAL
                                        .INSTANCE_NODE_ID.eq(
                                        FrameworkBuiltInServices.MCP_INSTANCE_NODE_ID)))
                .isEqualTo(1);
        assertThat(
                        dsl.fetchCount(
                                io.framework.auth.internal.jooq.Tables
                                        .FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT,
                                io.framework.auth.internal.jooq.Tables
                                        .FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT
                                        .ACTOR_NODE_ID
                                        .eq(administrator.humanIdentityNodeId())
                                        .and(
                                                io.framework.auth.internal.jooq.Tables
                                                        .FW_AUTH_SERVICE_CREDENTIAL_AUDIT_EVENT
                                                        .REASON_CODE.eq(
                                                        "BUILTIN_SERVICE_BOOTSTRAP"))))
                .isEqualTo(1);

        Files.delete(credentialFile);
        assertThatThrownBy(() -> provisioner.run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("credential file is missing");
    }
}
