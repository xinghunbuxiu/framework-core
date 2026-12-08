package io.framework.core.gate;

@FunctionalInterface
public interface InvocationSecurity {
    AuthenticatedContext authenticateAndAuthorize(
        NodeManifest.Entry entry,
        InvocationRequest request
    );
}
