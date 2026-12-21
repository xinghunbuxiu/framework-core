# ADR-0028: Secret Center — reserved `SYS/SECRET` Node

- Status: Accepted
- Date: 2026-12-16
- Decision owners: Framework Core
- Relates to: ADR-0027

## Context

Integration Center CONNECTION instances need an opaque `secretRef` before mutable
create/update can exist. The previous monolith mixed secret handles, merchant scope,
ENV/Vault providers, and payment/device concerns into one large service surface.

Framework Core needs a **narrow, Node-owned Secret Center**: register handles, store
managed material as ciphertext, and resolve plaintext only in-process. Gate must never
return secret material. Credentials must never live in Node attributes.

## Decision

1. Secret Center is a Framework-owned capability exposed through a reserved Node:
   - NodeType: `SYS/SECRET`
   - Node: reserved stable ID provisioned by `PlatformBootstrap`
2. Gate actions (HUMAN Platform Administrator only; defense-in-depth with
   `PlatformAdministratorGuard`):
   - `secret.ref.register` — register/upsert handle metadata (no plaintext)
   - `secret.ref.list` — page metadata including `hasMaterial`
   - `secret.ref.get` — one handle metadata including `hasMaterial`
   - `secret.material.put` — upload plaintext once; persist AES-GCM ciphertext only;
     response is metadata only
3. There is **no** Gate `secret.resolve` action. Plaintext resolution is in-process only
   via `io.framework.api.secret.SecretMaterialAccess` (`framework.secret.material` /
   `1.0.0`) for Core and granted first-party plugins.
4. Opaque handle format: `secret:<id>` or `certificate:<id>` (aligned with CONNECTION
   fixture refs). Plaintext-looking values are rejected at the handle boundary.
5. First slice providers: `MANAGED` (ciphertext in `fw_secret_material`) and `ENV`
   (`provider_ref` = env var name). No Vault/KMS in this slice.
6. Optional `ownerAppCode` scopes which App may bind a handle into CONNECTION (and
   similar) records. Unowned handles are platform-only until assigned.
7. `SYS/PLUGIN` remains the only plugin-administration Node. Secret Center is not a
   plugin and does not create a second plugin-management surface.

## Non-goals

- Merchant/store multi-tenant columns from the monolith
- Gate-exposed resolve or any HTTP response containing plaintext
- Third-party plugin access to `SecretMaterialAccess` without an explicit service grant
- Certificate lifecycle or external KMS（密钥环与显式重加密轮换见 ADR-0127）

## Consequences

- CONNECTION dynamic create can require a registered, usable `secretRef` without storing
  credentials on the CONNECTION Node.
- Operators register handles and put managed material through `SYS/SECRET`.
- Existing CONNECTION fixture stubs keep opaque `secretRef` strings; binding them to
  real material is an operator/deploy concern after this slice.
