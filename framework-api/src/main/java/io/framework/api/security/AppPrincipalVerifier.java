package io.framework.api.security;

import java.util.UUID;

/**
 * Locks and verifies the current App/instance/identity relation chain in the caller's transaction.
 */
public interface AppPrincipalVerifier {
    PrincipalSnapshot validate(UUID instanceId, UUID identityId);

    record PrincipalSnapshot(
            UUID appNodeId,
            UUID instanceNodeId,
            UUID identityNodeId,
            long appRevision,
            long instanceRevision,
            long identityRevision) {}
}
