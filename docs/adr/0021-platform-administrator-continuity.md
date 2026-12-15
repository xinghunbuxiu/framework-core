# ADR-0021: Platform Administrator Continuity

- Status: Accepted
- Date: 2026-12-15
- Scope: Framework Core platform-wide HUMAN administrator identity and membership lifecycle

## Context

The reserved Platform Administrator role protects Framework administration. The previous implementation allowed the final administrator membership to be revoked, allowed a HUMAN Node carrying that membership to be archived or tombstoned, allowed an administrator membership to have a finite validity period, and did not persist completion of first-administrator provisioning.

Those paths could leave a running installation without a usable Framework administrator or allow an enabled bootstrap configuration to provision again after a restart.

## Decision

### 1. Permanent administrator invariant

At all times, the Framework must retain at least one active HUMAN identity with an active, permanent membership in the reserved Platform Administrator role.

A permanent membership has no `valid_until`. The Framework Auth management path must reject creation of a time-limited Platform Administrator membership.

### 2. Serialized membership mutations

All operations that can change Platform Administrator membership must serialize on the reserved Platform Administrator role Node row using a database row lock. The lock is acquired before locking or mutating a membership relation or HUMAN Node.

Revoking an administrator membership is allowed only when another active HUMAN identity has an active, permanent Platform Administrator membership. The check and relation transition occur in the same transaction while holding the role lock. This prevents two concurrent revocations from both observing the other administrator and removing both.

### 3. Administrator identity protection

A HUMAN Node that has ever been assigned the reserved Platform Administrator role cannot be archived or tombstoned, even after that administrator membership is revoked. This protects the administrator account itself from deletion; it is stronger than merely preventing deletion of the last active administrator.

Password and credential changes are separate from HUMAN Node deletion and role membership mutation. A password-change/reset capability is a required account-management behavior and, when implemented, must update credential state only; it must not remove administrator membership. The current HUMAN implementation supports credential creation and password authentication but does not yet expose a password-change/reset operation. That gap must not be represented as an already-supported feature.

An administrator may be demoted only through the protected membership lifecycle, and only while another permanent administrator remains. Demotion does not make the HUMAN identity deletable.

### 4. First-administrator provisioning is one-shot

The initial administrator provisioner must use a persistent bootstrap-state row protected by `SELECT FOR UPDATE`. The marker is committed in the same transaction as HUMAN identity creation, password credential creation, and administrator membership creation.

A failed transaction leaves the marker pending and can be retried after correcting the cause. A completed marker permanently prevents the initial provisioning switch from creating another first administrator. Re-enabling the startup property after completion must fail closed; it must never silently select or create a replacement account. On subsequent startup, a completed marker also requires at least one active HUMAN identity with an active, permanent administrator membership; otherwise Core startup fails closed.

The operator must remove the temporary bootstrap password and disable the startup switch after successful provisioning.

### 5. Recovery boundary

This decision does not introduce an unauthenticated HTTP recovery endpoint, a permanent bypass credential, or an automatic administrator recreation path. The current HUMAN implementation has no password-change/reset operation; that capability requires its own authorization, audit and session-invalidation design. Recovery when every administrator has lost access requires a separate reviewed decision with explicit operator authentication, audit provenance, one-time semantics, and closure behavior.

## Required acceptance evidence

- Last permanent administrator membership cannot be revoked.
- A non-final administrator membership can be revoked while another permanent administrator remains.
- Finite validity for the reserved Platform Administrator membership is rejected.
- Concurrent attempts to revoke two administrator memberships cannot remove the last permanent administrator.
- A HUMAN Node with current or historical Platform Administrator membership cannot be archived or tombstoned.
- A delivered password-change/reset flow updates the password credential and leaves administrator membership unchanged; until that flow exists, documentation and UI must not claim password changes are supported.
- First-administrator provisioning succeeds once, persists completion, and refuses a second execution after restart.
- A completed bootstrap marker with no active permanent administrator prevents Core startup.
- A failed initial provisioning transaction leaves no partial HUMAN identity, credential, membership, or completed marker.
- Fresh PostgreSQL migration, jOOQ Codegen, baseline generation, and the full Core/MCP test suite pass.
