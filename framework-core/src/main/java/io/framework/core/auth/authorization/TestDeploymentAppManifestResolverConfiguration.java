package io.framework.core.auth.authorization;

import io.framework.api.app.AppManifestResolver;
import io.framework.api.app.AppManifestSnapshot;
import io.framework.core.gate.GateRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Opt-in App Manifest projection for isolated test deployments only.
 * Production must supply a trusted registry-backed {@link AppManifestResolver}; without one,
 * App action requests and invocations fail closed.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "framework.auth.test-app-manifest-resolver",
    name = "enabled", havingValue = "true")
public class TestDeploymentAppManifestResolverConfiguration {

    @Bean
    @ConditionalOnMissingBean(AppManifestResolver.class)
    AppManifestResolver testDeploymentAppManifestResolver(GateRegistry gate) {
        return appNodeId -> {
            Set<String> permissions = new HashSet<>();
            permissions.add("auth.app-action-request.submit");
            permissions.addAll(gate.externalEntries().stream()
                .map(entry -> entry.declaration().action())
                .toList());
            return Optional.of(new AppManifestSnapshot(appNodeId, "1", permissions, "a".repeat(64)));
        };
    }
}
