package io.framework.core.gate;

import io.framework.api.node.NodeManifest;
import org.springframework.stereotype.Component;

/**
 * Auth-owned read projection of the shared immutable Gate runtime snapshot. Publication is
 * exclusively performed by GateRuntimeRegistry.
 */
@Component
public class AuthPolicyRegistry {
    public record Policy(
            java.util.UUID nodeId,
            NodeManifest.Requirement clientAuthentication,
            NodeManifest.Requirement humanAuthentication,
            NodeManifest.Requirement authorization) {}

    private final GateRuntimeRegistry runtime;

    public AuthPolicyRegistry(GateRuntimeRegistry runtime) {
        this.runtime = runtime;
    }

    public Policy find(String action) {
        return runtime.findPolicy(action);
    }

    public int policyCount() {
        return runtime.policyCount();
    }
}
