package io.framework.core.authorization;

import io.framework.api.app.AppManifestResolver;
import io.framework.api.app.AppManifestSnapshot;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Enforces the authoritative current App Manifest projection. No local Manifest registry or
 * permissive default is provided: without a trusted resolver, App authorization fails closed.
 */
@Service
public class AppManifestAuthorization {
    private final Optional<AppManifestResolver> resolver;

    public AppManifestAuthorization(Optional<AppManifestResolver> resolver) {
        this.resolver = resolver;
    }

    public AppManifestSnapshot requireCurrentDeclaration(UUID appNodeId, String actionId) {
        return requireCurrentDeclaration(appNodeId, null, actionId);
    }

    public AppManifestSnapshot requireCurrentDeclaration(
            UUID appNodeId, String expectedVersion, String actionId) {
        if (appNodeId == null || actionId == null || actionId.isBlank())
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Authenticated App identity and exact action ID are required");
        AppManifestResolver trustedResolver =
                resolver.orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.SERVICE_UNAVAILABLE,
                                        "Trusted App Manifest resolver is not configured"));
        final Optional<AppManifestSnapshot> resolved;
        try {
            resolved = trustedResolver.resolveCurrent(appNodeId);
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Trusted App Manifest resolution failed",
                    exception);
        }
        AppManifestSnapshot snapshot =
                resolved.orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.FORBIDDEN,
                                        "App has no currently published Manifest version"));
        if (!appNodeId.equals(snapshot.appNodeId()))
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "App Manifest resolver returned a snapshot for a different App identity");
        if (expectedVersion != null && !expectedVersion.equals(snapshot.version()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "App Manifest version is no longer current");
        if (!snapshot.permissions().contains(actionId))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "App Manifest does not declare the exact requested Gate action");
        return snapshot;
    }
}
