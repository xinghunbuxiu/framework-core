package io.framework.core.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.api.app.AppManifestResolver;
import io.framework.api.app.AppManifestSnapshot;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class AppManifestAuthorizationTest {
    private final UUID appNodeId = UUID.randomUUID();
    private final AppManifestSnapshot current =
            new AppManifestSnapshot(appNodeId, "2.4.1", Set.of("documents.read"), "a".repeat(64));

    @Test
    void acceptsOnlyAnExactPermissionFromTheCurrentPublishedManifest() {
        AppManifestResolver resolver = mock(AppManifestResolver.class);
        when(resolver.resolveCurrent(appNodeId)).thenReturn(Optional.of(current));

        AppManifestSnapshot result =
                new AppManifestAuthorization(Optional.of(resolver))
                        .requireCurrentDeclaration(appNodeId, "2.4.1", "documents.read");

        assertThat(result).isEqualTo(current);
        verify(resolver).resolveCurrent(appNodeId);
    }

    @Test
    void rejectsManifestVersionThatIsNotTheCurrentPublishedVersion() {
        AppManifestResolver resolver = mock(AppManifestResolver.class);
        when(resolver.resolveCurrent(appNodeId)).thenReturn(Optional.of(current));

        assertStatus(
                HttpStatus.CONFLICT,
                () ->
                        new AppManifestAuthorization(Optional.of(resolver))
                                .requireCurrentDeclaration(appNodeId, "2.4.0", "documents.read"));
    }

    @Test
    void rejectsPermissionNotDeclaredByTheCurrentManifest() {
        AppManifestResolver resolver = mock(AppManifestResolver.class);
        when(resolver.resolveCurrent(appNodeId)).thenReturn(Optional.of(current));

        assertStatus(
                HttpStatus.FORBIDDEN,
                () ->
                        new AppManifestAuthorization(Optional.of(resolver))
                                .requireCurrentDeclaration(appNodeId, "documents.write"));
    }

    @Test
    void rejectsManifestSnapshotBoundToAnotherApp() {
        AppManifestResolver resolver = mock(AppManifestResolver.class);
        when(resolver.resolveCurrent(appNodeId))
                .thenReturn(
                        Optional.of(
                                new AppManifestSnapshot(
                                        UUID.randomUUID(),
                                        "2.4.1",
                                        Set.of("documents.read"),
                                        "b".repeat(64))));

        assertStatus(
                HttpStatus.BAD_GATEWAY,
                () ->
                        new AppManifestAuthorization(Optional.of(resolver))
                                .requireCurrentDeclaration(appNodeId, "documents.read"));
    }

    @Test
    void failsClosedWhenNoTrustedResolverOrPublishedManifestExists() {
        assertStatus(
                HttpStatus.SERVICE_UNAVAILABLE,
                () ->
                        new AppManifestAuthorization(Optional.empty())
                                .requireCurrentDeclaration(appNodeId, "documents.read"));

        AppManifestResolver resolver = mock(AppManifestResolver.class);
        when(resolver.resolveCurrent(appNodeId)).thenReturn(Optional.empty());
        assertStatus(
                HttpStatus.FORBIDDEN,
                () ->
                        new AppManifestAuthorization(Optional.of(resolver))
                                .requireCurrentDeclaration(appNodeId, "documents.read"));
    }

    @Test
    void resolverFailureFailsClosed() {
        AppManifestResolver resolver = mock(AppManifestResolver.class);
        when(resolver.resolveCurrent(appNodeId))
                .thenThrow(new IllegalStateException("registry unavailable"));

        assertStatus(
                HttpStatus.SERVICE_UNAVAILABLE,
                () ->
                        new AppManifestAuthorization(Optional.of(resolver))
                                .requireCurrentDeclaration(appNodeId, "documents.read"));
    }

    private void assertStatus(HttpStatus expected, Runnable operation) {
        assertThatThrownBy(operation::run)
                .isInstanceOf(ResponseStatusException.class)
                .extracting(error -> ((ResponseStatusException) error).getStatusCode())
                .isEqualTo(expected);
    }
}
