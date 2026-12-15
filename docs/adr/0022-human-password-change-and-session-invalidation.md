# ADR-0022: HUMAN Password Change and Session Invalidation

- Status: Accepted
- Date: 2026-12-15
- Scope: Framework HUMAN password credentials

## Context

HUMAN identities need a secured way to change their own password. A password change must not mutate the HUMAN Node or any Framework Role membership. This is especially important for a HUMAN identity holding the reserved Platform Administrator role: changing its password must preserve its administrator membership and must not make the identity deletable.

A password change also invalidates all authentication material derived from the old credential. Merely changing the password hash would leave old access sessions, refresh tokens and session-bound OAuth grants with misleading active state.

## Decision

1. Password change is a self-service HUMAN operation. The caller must present a currently valid HUMAN session, its own current password, and a new password.
2. The new password follows the existing password length policy (10–256 characters), is hashed with the existing PBKDF2-HMAC-SHA256 implementation, and is never returned or logged.
3. The operation locks and verifies the caller's credential and HUMAN identity, then verifies that the current session is active and bound to that exact credential and identity. A credential/session mismatch is rejected.
4. A successful change updates only the credential hash and revision, resets failed-attempt/lock state, and appends a HUMAN-attributed credential audit event in the same transaction.
5. Every active session for that credential is revoked, along with all active refresh tokens and OAuth grants bound to those sessions. Session and refresh-token revocations are attributed to the HUMAN credential lifecycle system actor. Audit failure rolls back the password change and all revocations.
6. Old access tokens become invalid through credential revision mismatch and explicit session revocation. The user must sign in again with the new password.
7. The operation is exposed as HUMAN-only Gate action `auth.human.password.change`. It is not an administrator-only action and is not discoverable through SERVICE-only MCP tool discovery.
8. Administrator-initiated password reset for another HUMAN, password recovery without the current password, credential suspension, and credential revocation are out of scope. They require separate authorization, audit and session-invalidation decisions.

## Acceptance

- Correct current password changes the hash and increments credential revision.
- Incorrect current password is rejected and contributes to the existing failed-attempt/lockout policy.
- The action cannot change another HUMAN's credential.
- A successful change revokes all active sessions, refresh tokens and session-bound OAuth grants.
- Password-change and session-revocation audit events are transactionally consistent.
- Audit failure rolls back credential mutation and every revocation.
- Platform Administrator membership and HUMAN identity remain unchanged.
