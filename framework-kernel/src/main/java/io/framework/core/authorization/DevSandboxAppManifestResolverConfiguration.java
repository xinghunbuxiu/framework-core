package io.framework.core.authorization;

import io.framework.api.app.AppManifestResolver;
import io.framework.core.gate.GateRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;

/**
 * Opt-in App Manifest sandbox for isolated developer deployments (ADR-0110). Production must use a
 * trusted registry-backed {@link AppManifestResolver}.
 *
 * <p>Enabled only by {@code framework.auth.app-manifest-sandbox.enabled=true}. No legacy alias
 * (ADR-0111).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(
        prefix = "framework.auth.app-manifest-sandbox",
        name = "enabled",
        havingValue = "true")
@EnableConfigurationProperties(AppManifestSandboxProperties.class)
public class DevSandboxAppManifestResolverConfiguration {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(DevSandboxAppManifestResolverConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(AppManifestResolver.class)
    AppManifestResolver devSandboxAppManifestResolver(
            GateRegistry gate, AppManifestSandboxProperties properties) throws Exception {
        String file = properties.getManifestFile();
        if (StringUtils.hasText(file)) {
            LOGGER.warn(
                    "App Manifest SANDBOX file mode active (file={}). NOT FOR PRODUCTION.", file);
            return DevSandboxAppManifestResolver.fromManifestFile(gate, file);
        }
        LOGGER.warn(
                "App Manifest SANDBOX open mode active (all EXTERNAL actions for any App Node). "
                        + "NOT FOR PRODUCTION. Set framework.auth.app-manifest-sandbox.enabled=false in prod.");
        return DevSandboxAppManifestResolver.open(gate);
    }

    @Bean
    ApplicationRunner appManifestSandboxStartupWarning(AppManifestSandboxProperties properties) {
        return args ->
                LOGGER.warn(
                        "**********************************************************************\n"
                                + "* App Manifest SANDBOX resolver is ENABLED (ADR-0110).                 *\n"
                                + "* Use only on isolated/dev Core. Disable before production.            *\n"
                                + "* manifest-file={} *\n"
                                + "**********************************************************************",
                        StringUtils.hasText(properties.getManifestFile())
                                ? properties.getManifestFile()
                                : "(open mode)");
    }
}
