package io.framework.core.auth;

import io.framework.api.app.AppManifestResolver;
import io.framework.api.app.AppManifestSnapshot;
import io.framework.api.node.NodeManifest;
import io.framework.core.gate.GateRegistry;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Test-only resolver. Production has no permissive Manifest registry fallback. */
@TestConfiguration
public class TestAppManifestResolverConfiguration {
    @Bean
    AppManifestResolver testAppManifestResolver(GateRegistry gate) {
        return appNodeId -> {
            Set<String> permissions = gate.externalEntries().stream()
                .filter(entry -> entry.declaration().clientAuthentication() == NodeManifest.Requirement.REQUIRED)
                .filter(entry -> entry.declaration().authorization() == NodeManifest.Requirement.REQUIRED)
                .map(entry -> entry.declaration().action())
                .collect(Collectors.toUnmodifiableSet());
            return Optional.of(new AppManifestSnapshot(appNodeId, "1", permissions, "a".repeat(64)));
        };
    }
}
