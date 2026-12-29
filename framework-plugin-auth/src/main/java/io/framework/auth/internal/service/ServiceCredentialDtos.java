package io.framework.auth.internal.service;

import java.time.OffsetDateTime;
import java.util.UUID;

public final class ServiceCredentialDtos {
    private ServiceCredentialDtos() {}

    public record IssuedCredential(
            UUID id,
            String clientId,
            String clientSecret,
            UUID appNodeId,
            UUID instanceNodeId,
            UUID identityNodeId,
            String status,
            OffsetDateTime expiresAt,
            long revision) {}

    public record CredentialPrincipal(
            UUID credentialId,
            String clientId,
            UUID appNodeId,
            UUID instanceNodeId,
            UUID identityNodeId,
            long appRevision,
            long instanceRevision,
            long identityRevision,
            long credentialRevision) {}

    public record CredentialView(
            UUID id,
            String clientId,
            UUID appNodeId,
            UUID instanceNodeId,
            UUID identityNodeId,
            String status,
            OffsetDateTime expiresAt,
            long revision,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {}
}
