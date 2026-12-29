package io.framework.api.app;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable projection of the currently published App Manifest version needed by Framework
 * authorization. The canonical Manifest asset and its lifecycle remain owned by the App registry;
 * this is not a second Manifest store.
 */
public record AppManifestSnapshot(
        UUID appNodeId, String version, Set<String> permissions, String sha256) {
    public AppManifestSnapshot {
        Objects.requireNonNull(appNodeId, "appNodeId");
        if (version == null || version.isBlank())
            throw new IllegalArgumentException("Manifest version is required");
        version = version.trim();
        permissions = Set.copyOf(Objects.requireNonNull(permissions, "permissions"));
        if (permissions.stream().anyMatch(permission -> permission == null || permission.isBlank()))
            throw new IllegalArgumentException(
                    "Manifest permissions must be non-empty exact action IDs");
        if (sha256 == null || !sha256.matches("[0-9a-f]{64}"))
            throw new IllegalArgumentException(
                    "Manifest SHA-256 must be 64 lowercase hexadecimal characters");
    }
}
