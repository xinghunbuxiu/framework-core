package io.framework.api.auth;

import java.util.UUID;

/**
 * Verified login evidence; session creation rechecks all identity and credential revisions
 * atomically.
 */
public record HumanPrincipal(
        UUID humanIdentityNodeId,
        UUID credentialId,
        long credentialRevision,
        long identityRevision) {}
