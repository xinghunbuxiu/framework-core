# ADR-0038: Plugin composition via Core + payment scope-only surface

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0033 (supersedes org-shaped account fields), ADR-0037 (generalizes USES)
- Supersedes: ADR-0033 §accountType/merchantUnitId/storeUnitId on account row;
  ADR-0037 store-named binding column and store→merchant→platform resolve ladder

## Context

Plugins must stay independently installable. Callers (Apps or other plugins) may
**use** another plugin’s capability, but must not compile against that plugin’s JAR
or embed its domain tree. Composition is like Android apps calling each other:
declare intent / required service, invoke through the system (Gate / Host SPI),
and pass the needed opaque context.

Payment previously mirrored organization hierarchy (`PLATFORM`/`MERCHANT`/`STORE`,
unit columns, tree resolve). That is soft strong-binding: payment only needs channel
credentials and who may use an account.

## Decision

### 1. Composition rule (ecosystem)

1. Plugin A **uses** Plugin B only via Core-mediated contracts (`requiredServices` +
   Gate / `PluginContext.service`). No plugin→plugin Maven/JAR dependency for business
   collaboration.
2. The **caller** owns product composition: if an App needs org units then payment, it
   reads org (or already knows unit IDs) and passes opaque `scopeRef`s into payment.
3. If a platform product needs richer graphs, it extends **its own** relation table or
   App logic — not by growing another plugin’s core account row.

### 2. Payment account surface (payment-only)

Account row / Gate DTO hold only payment material:

- `accountId`, `displayName`, `channel`, `merchantNo`, `channelAppId`, `notifyUrl`
- `apiSecretRef`, `certificateSecretRef`, `ownerAppCode`, `status`, `revision`

Removed from account: `accountType`, `merchantUnitId`, `storeUnitId`.

### 3. Opaque scope binding

Host table `fw_plugin_payment_account_use` binds `scope_ref` → `account_id`
(renamed from `store_unit_id`). `scope_ref` is opaque; may equal an org unit ID when
the App chooses, but payment never validates org.

Gate actions:

- `payment.account.bind-scope` / `unbind-scope` / `list-bindings`
- `payment.account.resolve` accepts ordered `scopeRefs[]` + `channel` (+ optional
  `channelAppId`). Walks refs in order; first ACTIVE binding to an ACTIVE account for
  that channel wins. **No** built-in store→merchant→platform ladder — App supplies
  the preference order (e.g. `[storeId, merchantId, platformScope]`).

### 4. Secret / exclusivity unchanged

- Secret usability remains payment-plugin responsibility via `framework.secret.material`.
- `framework.payment.account` exclusive to `io.framework.payment`; ACTIVE-only register.

## Non-goals

- Compile-time payment↔organization coupling
- Re-introducing org ladder inside payment resolve
- Migrating bindings to `fw_node_relation` in this slice (still future)

## Consequences

- Apps that previously relied on payment-internal tree resolve must pass `scopeRefs`
  in the order they want.
- Organization and payment stay independently installable; joint products compose at
  App / Gate call sites.
