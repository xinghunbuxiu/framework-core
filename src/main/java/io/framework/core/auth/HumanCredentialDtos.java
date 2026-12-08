package io.framework.core.auth;

import java.time.OffsetDateTime;
import java.util.UUID;

public final class HumanCredentialDtos {
    private HumanCredentialDtos() {}

    public record CreatedIdentity(UUID humanIdentityNodeId, UUID credentialId,
                                  String credentialType, String identifier) {}

    public record HumanPrincipal(UUID humanIdentityNodeId, UUID credentialId,
                                 long credentialRevision) {}

    public record CredentialView(UUID id, UUID humanIdentityNodeId, String credentialType,
                                 String identifier, String status, long revision,
                                 int failedAttempts, OffsetDateTime lockedUntil,
                                 OffsetDateTime lastAuthenticatedAt,
                                 OffsetDateTime createdAt, OffsetDateTime updatedAt) {}
}
