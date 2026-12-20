# ADR-0109: App developer experience & multi-App institution tenancy

- Status: Accepted (contract / docs first; runtime packs later)
- Date: 2026-12-20
- Decision owners: Framework Core
- Relates to: ADR-0010, ADR-0038, ADR-0008, ADR-0044, DELIVERY_CONTROL APP-01

## Context

First-party verticals (dining / KMS / HCIS / elderly care) already share one company
stack. Framework’s job is **not** to re-implement those products, but to host a
**capability ecosystem** so many Apps—including future **third-party Apps**—compose
Gate actions with minimal glue, while one institution can run multiple Apps with
**shared org/people** and **isolated business data**.

Today: Gate catalog, App request/review/grant, Manifest binding port, and
`PLUGIN_AUTHORING` exist. Missing: a first-class **App authoring path**, an explicit
**multi-App tenancy contract**, and **capability packs** so newcomers are not lost in
dozens of plugin ADRs. Original Framework “supports third-party Apps” refers to
**App principals calling Gate**, not in-process third-party **plugins** (still out of
v1 sandbox scope).

## Decision

### 1. Two developer surfaces (do not conflate)

| Surface | Who | Runs where | v1 stance |
|---|---|---|---|
| **App** | Internal or third-party product teams | Outside Core process; SERVICE/HUMAN → Gate | **Supported target**; improve DX now |
| **Plugin** | Trusted first-party capability owners | In-process Host | Trusted only; arbitrary third-party plugins **out of v1** |

Third-party **Apps** are welcome. Third-party **executable plugins** remain deferred
until out-of-process isolation exists.

### 2. Multi-App × one institution (tenancy contract)

1. **Institution spine (shared)**: Organization units + members + DataScope live in
   `io.framework.organization` (and Auth HUMAN identity). Multiple Apps may resolve
   the same unit/member graph when granted.
2. **App business data (isolated)**: Each App owns its domain stores (orders, tickets,
   care plans, …). Framework plugins store only **capability materials** keyed by
   opaque `scopeRef` / ids the **caller** supplies (ADR-0038)—never embed another
   App’s domain tree.
3. **Authorization (per App)**: Exact `APP.GRANTS_ACTION` + Manifest version/hash
   (ADR-0010). Sharing an org does **not** share grants across Apps.
4. **Scope naming**: Callers SHOULD namespace `scopeRef` with institution + App
   identity when binding payment/device/etc. (e.g. opaque UUID of a unit Node is fine;
   Apps must not assume global uniqueness of bare business keys across Apps).
5. **Suspension**: `APP.SUSPENDED` pauses one App without tearing down shared org.

### 3. Capability packs (documentation + future install assist)

Define **packs** as named dependency sets (not new Core Nodes in this slice):

- Example: `pack.dining` → organization + payment + device + event (+ secret)
- Example: `pack.kms` → organization + device + event
- Example: `pack.hcis` → organization + integration + storage (+ event/scheduler)

Packs are published in `APP_AUTHORING.md`. Runtime “one-click grant pack” is a
**later** Gate/admin feature; this ADR only freezes the concept and naming.

### 4. App developer journey (required docs)

Ship `docs/APP_AUTHORING.md` as the **approved path** for new App engineers/AI:

1. Register App Node + SERVICE credential  
2. Publish Manifest (external registry) + configure `AppManifestResolver`  
3. Discover EXTERNAL actions via `GET /gate/catalog` / MCP tools/list  
4. Request → review → grant exact actions  
5. Compose with opaque scopes; never depend on plugin JARs  
6. Use test console / echo fixture for first successful Gate call  

### 5. Hard DX blockers to treat as product bugs

- No production Manifest resolver → App actions fail closed (APP-01): **must** ship a
  documented sandbox resolver profile for newcomers (test/dev only).
- No single App-facing guide (only plugin authoring): fixed by `APP_AUTHORING.md`.
- Catalog without “starter recipes”: packs + copy-paste call chains in authoring doc.

## Non-goals

- Low-code page runtime inside Core (belongs to Studio / App hosts)
- Third-party in-process plugins
- Migrating dining/KMS/HCIS domain schemas into Framework tables
- Marketplace billing / metering (post-v1)

## Consequences

- Framework messaging shifts from “more first-party plugins” to **App composition
  friendliness** while keeping capability plugins stable.
- Multi-App sharing is protocolized; Apps stop inventing conflicting org embeds.
- Sandbox Manifest resolver: ADR-0110. Catalog packs + submit-pack: ADR-0111.
  Test console packs workspace: ADR-0112. Pending list + review-batch: ADR-0113.
  Further portal polish is optional; not more vertical domain tables in Core.
