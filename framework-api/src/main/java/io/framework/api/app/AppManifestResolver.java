package io.framework.api.app;

import java.util.Optional;
import java.util.UUID;

/**
 * Port to the authoritative App asset registry.
 *
 * <p>Implementations must resolve the currently published immutable Manifest version for the
 * supplied Framework App Node identity, verify the registry's source authenticity and App binding,
 * and return the canonical content hash. Implementations must not return a stale cached version.
 * Framework rechecks the exact version and permission on every App action.
 *
 * <p>The full Manifest schema, assets, versions, approvals and publication lifecycle remain owned
 * by the App registry; this port exposes only the authorization projection.
 */
@FunctionalInterface
public interface AppManifestResolver {
    Optional<AppManifestSnapshot> resolveCurrent(UUID appNodeId);
}
