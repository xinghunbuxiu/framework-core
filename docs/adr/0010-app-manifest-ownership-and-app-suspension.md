# ADR-0010: App Manifest ownership and App operational suspension

- Status: Accepted
- Date: 2026-12-12
- Scope: Framework App identity, authorization binding, and operational suspension

## Context

The canonical App Manifest schema is maintained by `xinghunbuxiu/a2-protocol` at `protocols/app-manifest/1.0.0/schema.json`. The full asset lifecycle belongs to the AI Business Runtime/asset registry, not to Framework Core.

The current `xinghunbuxiu/ai_business` repository has an in-memory `AssetRegistry`, a PostgreSQL schema for assets, versions, approvals, releases, dependency pins and audit events, and an `AssetRepository` port. It does not yet provide a production PostgreSQL `AssetRepository` implementation or an HTTP/API operation to resolve an exact published App Manifest version. Its README explicitly identifies the in-memory registry as the current adapter until persistence and tenant isolation are implemented.

Framework Core therefore cannot currently verify that an App-supplied manifest identifier/version is a published immutable asset. Creating a second full Manifest registry in Framework would duplicate ownership and permit drift.

## Decisions

### 1. Manifest ownership

- `a2-protocol` remains the canonical protocol/schema source.
- `ai_business` owns the full App Manifest asset, its immutable versions, dependency resolution, publication and deprecation lifecycle.
- Framework owns the App Node identity and the authorization binding to an exact published Manifest version.
- Framework will not create a parallel full `fw_app_manifest` registry or copy the full Manifest asset into Framework tables.
- The Framework binding will be created only from a trusted exact-version resolver result. Caller-supplied `published` status, permissions or version strings are not proof of publication.
- Until the registry exposes a production exact-version read contract, Manifest-bound App authorization must fail closed. Do not preserve the current accidental equivalence between the Gate Node Manifest version and the App Manifest semantic version.

### 2. Permission mapping

- In the Framework adapter profile, each App Manifest `permissions` entry is one exact Gate action ID.
- Wildcards, prefixes, inferred action families and implicit permissions are not supported.
- A declared permission is only a declaration. It does not create a Framework grant.
- An App action request must be present in the active Manifest's declared permission set. Platform Administrator review still creates the effective `APP.GRANTS_ACTION` relation.
- An action request records the App Manifest semantic version, not the Gate Node Manifest version.
- A grant is bound to the Manifest version under which it was approved. Activating a new Manifest version makes grants from the prior version ineffective until explicitly requested and approved again. This prevents a removed permission from silently becoming effective if it is later re-added.

### 3. App operational suspension

- Operational suspension is represented by an active `APP.SUSPENDED` relation from an App Node to the Platform Node.
- The relation is `MANY_TO_ONE`: each App can have at most one active suspension relation, while the Platform Node can be the target of many suspended Apps.
- Only a Platform Administrator can create or revoke this relation through the protected `auth.app.suspend` and `auth.app.resume` Gate actions.
- The relation requires a non-empty reason. Relation audit records the actual HUMAN actor for both creation and revocation; the Gate authorization decision is recorded independently.
- While the relation is effective, `AppPrincipalGuard` rejects SERVICE token validation and `FrameworkActionAuthorization` independently rejects App grants.
- Suspension does not cascade into credential or grant mutations. Existing credentials and grants remain unchanged but are unusable while the App is suspended. Resuming the App makes only still-valid, non-revoked credentials and grants usable again.
- A security incident requiring permanent invalidation must explicitly revoke the relevant credentials and grants; suspension is a reversible operational pause, not credential rotation.

## Consequences

- App suspension is implemented without a new authorization table or a generic public controller. It uses the existing Node relation and audit model.
- The App Manifest integration remains incomplete until `ai_business` provides durable exact-version resolution. The next cross-project dependency is the production AssetRepository and a trusted published-version read API; Framework then adds the resolver adapter and the App Node binding.
- The current `AppAuthorizationService` input that accepts `manifestVersion` and checks it against the Gate registry is not the final contract. It must be replaced by a server-derived active App Manifest binding before Manifest-bound authorization is considered complete.
- No production deployment is implied by this ADR.


## Framework-side authorization projection

The Framework does not create a second App Manifest or Asset Registry. Its integration contract is the `framework-api` port `AppManifestResolver`:

- `resolveCurrent(appNodeId)` returns the authoritative current immutable snapshot: Framework App Node ID, Manifest version, exact Framework action permission IDs, and canonical SHA-256.
- The resolver implementation is responsible for source authenticity, App identity binding, immutable-version semantics, and non-stale reads. The Framework does not cache this result.
- The Framework rejects a missing resolver with HTTP 503, an App with no published Manifest with HTTP 403, a stale requested version with HTTP 409, and an invalid App binding with HTTP 502.
- `APP.REQUESTS_ACTION` records both `manifestVersion` and `manifestHash`. Submission and review recheck the current snapshot. Runtime authorization requires the current Manifest to declare the exact action and requires the approved request's version and hash to match that current snapshot.
- Publishing a new Manifest version therefore makes grants approved against the previous version/hash ineffective. The App must request and obtain approval against the new version.

The Framework-side port and enforcement are implemented. The production resolver adapter remains an external integration deliverable; until it is configured, App action requests and App action invocations fail closed. The test suite uses an explicitly test-only resolver fixture. No changes to the external App registry are part of this Framework repository task.
