package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;

/** Validates required principals and authorizes the exact action before any handler executes. */
@FunctionalInterface
public interface InvocationSecurity {
    AuthenticatedContext authenticateAndAuthorize(
            NodeManifest.Entry entry, InvocationRequest request);
}
