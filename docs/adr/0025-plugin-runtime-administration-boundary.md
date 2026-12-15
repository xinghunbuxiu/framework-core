# ADR-0025: Plugin Runtime Administration Boundary

- Status: Accepted for v1 administration scope
- Date: 2026-12-16
- Decision owners: Framework Core

## Context

The Plugin Runtime already has durable installation records, revision-guarded state transitions, a runtime coordinator, atomic Gate/Auth publication, invocation draining, startup recovery, and compensation. The reserved `SYS/PLUGIN` Node exposes service-grant administration; installation-record read actions are being added as the first lifecycle-management surface.

The existence of public Spring service methods is not an administrator-facing management interface. Lifecycle operations must enter through Gate and use the same Platform Administrator boundary as service-grant administration.

The current runtime is intentionally single-active-Core and supports trusted first-party plugins only. It does not provide an authenticated publisher/release registry or a safe arbitrary-upload workflow.

## Decisions

1. `SYS/PLUGIN` is the sole Framework-owned Node for plugin administration. Do not add a second plugin-management Node, generic admin controller, or plugin-specific authorization model.
2. Every externally callable plugin lifecycle action must:
   - require one HUMAN principal in its Gate Manifest;
   - require Framework authorization;
   - repeat `PlatformAdministratorGuard.requireHumanAdministrator(context)` in its handler;
   - use revision-guarded lifecycle operations where a state transition can race;
   - never accept a caller-supplied actor identity.
3. Lifecycle reads are administrator-only. Do not expose installation records, artifact digests, failure details, or runtime state through public unauthenticated discovery.
4. Disable, cleanup retry, and uninstall must preserve the existing runtime coordinator's invocation-drain, Gate withdrawal, provider close, Node archival, and durable audit semantics. A timeout is a pending operation, not a successful disable/uninstall.
5. Installation must consume only a server-controlled, immutable, verified first-party artifact source. Gate input must never accept an arbitrary filesystem path, URL, JAR bytes, or caller-controlled artifact-store key.
6. Re-enable must be a distinct coordinator operation with dependency-aware artifact verification and runtime reconstruction. It must not be implemented by directly changing the durable status from DISABLED to ACTIVE, nor by calling startup recovery with weakened checks.
7. Upgrade, rollback, artifact garbage collection, publisher signatures, third-party uploads, and multi-instance lifecycle coordination remain separate capabilities and are not implied by this administration boundary.

## Current implementation boundary

Implemented:
- Reserved `SYS/PLUGIN` Node and NodeType.
- Platform Administrator exact-action grants for service-grant administration and installation list/get.
- Gate and service-level administrator checks for grant create/revoke/regrant/read.
- HUMAN-only, authorization-required Gate actions `plugin.installation.list` and `plugin.installation.get`, with a repeated handler-level Platform Administrator check.
- Installation listing uses deterministic plugin-ID keyset pagination (1–100 records per page); responses omit the internal artifact-store key and expose only the digest and operational installation metadata.
- Internal runtime install, disable, uninstall, cleanup retry, startup recovery, and graceful shutdown orchestration.

Not yet implemented:
- Gate actions for disable, cleanup retry, and uninstall.
- Gate actions for disable, cleanup retry, and uninstall.
- Explicit dependency-aware re-enable orchestration.
- A server-controlled first-party artifact release source and administrator-triggered installation action.

Until those capabilities are implemented and tested, plugin lifecycle management remains an internal Framework capability and must not be described as complete in the management interface.

## Consequences

- Service-grant administration and lifecycle administration share one reserved Node and one administrator trust boundary.
- No arbitrary JAR upload or filesystem path traversal surface is introduced.
- The v1 trusted first-party release process must be defined before an install action is exposed.
- Tests must cover non-administrator denial, successful administrator operations, revision conflicts, drain timeout/retry, dependency ordering, and failure compensation.
- No database migration is required by this boundary decision.
