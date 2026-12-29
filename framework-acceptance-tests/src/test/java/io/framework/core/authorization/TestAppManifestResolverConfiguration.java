package io.framework.core.authorization;

import io.framework.api.app.AppManifestResolver;
import io.framework.api.app.AppManifestSnapshot;
import io.framework.core.gate.GateRegistry;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Test-only resolver. Production has no permissive Manifest registry fallback. */
@TestConfiguration
public class TestAppManifestResolverConfiguration {
    @Bean
    AppManifestResolver testAppManifestResolver(GateRegistry gate) {
        return appNodeId -> {
            Set<String> permissions = new HashSet<>();
            permissions.addAll(
                    Set.of(
                            "document.read",
                            "test.human.profile",
                            "test.human.other",
                            "test.role.protected",
                            "test.auth.human-session",
                            "test.auth.service-credential"));
            permissions.addAll(
                    gate.externalEntries().stream()
                            .map(entry -> entry.declaration().action())
                            .toList());
            return Optional.of(
                    new AppManifestSnapshot(appNodeId, "1", permissions, "a".repeat(64)));
        };
    }
}
