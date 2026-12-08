package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;

@FunctionalInterface
public interface InvocationSecurity {
    AuthenticatedContext authenticateAndAuthorize(
        NodeManifest.Entry entry,
        InvocationRequest request
    );
}
