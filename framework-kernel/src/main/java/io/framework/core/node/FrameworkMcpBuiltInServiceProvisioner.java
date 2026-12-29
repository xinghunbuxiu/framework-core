package io.framework.core.node;

import io.framework.api.security.AuthenticatedContext;
import io.framework.api.security.AuthenticationProvisioning;
import io.framework.api.security.FrameworkServiceCredentialFile;
import io.framework.core.jooq.Tables;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 首次部署时创建 Framework MCP 的内置平台身份和 SERVICE 凭据。
 *
 * <p>凭据文件是 Core 与 MCP 之间唯一的密钥交付边界；数据库存在历史但文件丢失时 失败关闭，禁止重启自动绕过吊销或重新生成另一套身份。
 */
@Component
@Order(200)
@ConditionalOnProperty(
        prefix = "framework.built-in-services.mcp",
        name = "enabled",
        havingValue = "true")
public class FrameworkMcpBuiltInServiceProvisioner implements ApplicationRunner {
    private final DSLContext dsl;
    private final AppRegistryService apps;
    private final AuthenticationProvisioning credentials;
    private final Path credentialFile;

    public FrameworkMcpBuiltInServiceProvisioner(
            DSLContext dsl,
            AppRegistryService apps,
            AuthenticationProvisioning credentials,
            @Value("${framework.built-in-services.mcp.credential-file:}") String credentialFile) {
        this.dsl = dsl;
        this.apps = apps;
        this.credentials = credentials;
        if (credentialFile == null || credentialFile.isBlank())
            throw new IllegalStateException("Framework MCP credential file must be configured");
        this.credentialFile = Path.of(credentialFile.trim());
        if (!this.credentialFile.isAbsolute())
            throw new IllegalStateException(
                    "Framework MCP credential file must use an absolute path");
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        UUID administratorId = initialAdministratorId();
        AppRegistryService.RegistrationView service = apps.ensureFrameworkMcpService();
        FrameworkServiceCredentialFile.Credential material;
        if (Files.exists(credentialFile)) {
            material = FrameworkServiceCredentialFile.read(credentialFile);
        } else {
            if (credentials.hasCredentialHistory(service.instanceNodeId()))
                throw new IllegalStateException(
                        "Framework MCP credential file is missing while database credential history exists");
            material = credentials.newCredentialMaterial();
            FrameworkServiceCredentialFile.writeNew(credentialFile, material);
        }
        credentials.ensureBuiltIn(
                new AuthenticatedContext(null, null, administratorId, Map.of()),
                service.instanceNodeId(),
                service.identityNodeId(),
                material);
    }

    private UUID initialAdministratorId() {
        var state =
                dsl.select(
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS,
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.HUMAN_NODE_ID)
                        .from(Tables.FW_PLATFORM_BOOTSTRAP_STATE)
                        .where(
                                Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATE_KEY.eq(
                                        PlatformBootstrapState.INITIAL_ADMINISTRATOR))
                        .forUpdate()
                        .fetchOne();
        if (state == null
                || !PlatformBootstrapState.COMPLETED.equals(
                        state.get(Tables.FW_PLATFORM_BOOTSTRAP_STATE.STATUS))
                || state.get(Tables.FW_PLATFORM_BOOTSTRAP_STATE.HUMAN_NODE_ID) == null) {
            throw new IllegalStateException(
                    "Framework MCP initialization requires a completed initial administrator bootstrap");
        }
        return state.get(Tables.FW_PLATFORM_BOOTSTRAP_STATE.HUMAN_NODE_ID);
    }
}
