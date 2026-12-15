# ADR-0024: Plugin Service Grant Administration Boundary

- Status: Accepted
- Date: 2026-12-15
- Decision owners: Framework Core

## Context

Plugin manifests declare required Framework services, but declarations are not grants. Runtime resolution already requires an exact manifest declaration, an active durable grant, and an exact registered contract version.

The durable grant state is managed by `PluginServiceGrantService`. Its current `grant`, `regrant`, and `revoke` methods enforce installation/registry constraints and revision-guarded transitions, but do not authenticate or authorize the operator. The service is an internal Spring component and has no protected Gate administration entry.

ADR-0004 explicitly requires grant/revoke operations to be exposed only through the platform administrator authorization boundary. `PluginContextFactory` is configuration-only and must not become an authorization mechanism.

## Decision

1. Plugin service grants are platform-owned security state. A Plugin Manifest can request a service but can never create, modify, or reactivate a grant.
2. Grant administration is exposed through a dedicated Framework-owned `SYS/PLUGIN` Node, separate from the plugin runtime and from the `SYS/AUTH` Node.
3. The Node exposes only narrow actions for:
   - creating a grant;
   - revoking an active grant;
   - reactivating a revoked grant with an expected revision;
   - reading one grant by exact plugin/service identity.
4. Every action requires a single HUMAN principal and Framework authorization in its Gate Manifest declaration.
5. Every handler repeats `PlatformAdministratorGuard.requireHumanAdministrator(context)`. The service methods that mutate grants also require the authenticated context and repeat this guard. Gate authorization and handler/service checks are defense in depth; no caller-supplied actor or Platform Node ID is accepted.
6. Read access to grant records is also administrator-only. Runtime's `isGranted` query remains an internal authorization decision and is not an administrative read API.
7. Grant transitions retain the existing exact service contract-version validation, plugin-installation validation, revision checks, and conflict behavior. Regrant is permitted only from REVOKED.
8. The deployment-owned `PluginContextFactory` remains responsible only for plugin configuration. It cannot grant service access or override `PluginServiceAccessService`.
9. No generic plugin-management endpoint, arbitrary grant API, App self-service grant path, or new authorization/registry subsystem is introduced.

## Non-goals

- Third-party plugin publisher trust, artifact signatures, or plugin marketplace.
- Plugin upgrade/rollback orchestration.
- Artifact garbage collection.
- Out-of-process plugin isolation or multi-instance runtime.
- A generic policy engine or a second RBAC model.

## Consequences

- Only a HUMAN who is an effective member of the reserved Platform Administrator role can administer plugin service grants.
- Gate's exact-action authorization is evaluated before handler dispatch, and the handler/service independently enforce the reserved administrator boundary.
- Existing runtime grant evaluation remains unchanged and continues to fail closed.
- Existing databases require no schema migration for this boundary.
- The current single-active-Core deployment restriction remains unchanged.

## Implementation notes

- The reserved `SYS/PLUGIN` Node and its `SYS/PLUGIN` NodeType are provisioned by Framework bootstrap with stable IDs. Ordinary Node update, archive, and delete operations cannot mutate the reserved Node.
- The four Gate action identifiers are centralized in `NodeCodes`; Platform Administrator exact-action grants are provisioned by bootstrap against the Plugin Node.
- Regrant requires the plugin installation to still exist, the requested service contract version to be registered, and the expected revision to match the revoked grant.
- The grant administration service receives the authenticated Gate context directly. It does not accept an actor Node ID from request input.
