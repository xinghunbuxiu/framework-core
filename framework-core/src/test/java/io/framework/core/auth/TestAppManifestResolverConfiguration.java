package io.framework.core.auth;

import io.framework.api.app.AppManifestResolver;
import io.framework.api.app.AppManifestSnapshot;
import io.framework.core.gate.GateRegistry;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.util.Optional;
import java.util.Set;
import java.util.HashSet;

/** Test-only resolver. Production has no permissive Manifest registry fallback. */
@TestConfiguration
public class TestAppManifestResolverConfiguration {
    @Bean
    AppManifestResolver testAppManifestResolver(GateRegistry gate) {
        return appNodeId -> {
            Set<String> permissions = new HashSet<>();
            permissions.add("document.read");
            permissions.addAll(gate.externalEntries().stream()
                .map(entry -> entry.declaration().action())
                .collect(Collectors.toSet()));
            return Optional.of(new AppManifestSnapshot(appNodeId, "1", permissions, "a".repeat(64)));
        };
    }
}
