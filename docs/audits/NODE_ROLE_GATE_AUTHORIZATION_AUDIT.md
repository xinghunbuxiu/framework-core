# Node / Role / Gate Authorization Audit

- Date: 2026-12-22
- Status: Closed (ADR-0159)
- Scope: Deploy-prep DELIVERY_CONTROL remaining item #2 — role scope and Framework-global vs App-owned business roles
- Non-goals: App Manifest production resolver (item #5), isolated test-env package (item #6), audit retention/export/WORM, production deploy

## 1. Model

| Concept | Representation | Key symbols |
|---|---|---|
| Role | `AUTH_ROLE` Node | `PlatformBootstrap.AUTH_ROLE_TYPE_ID`, `NodeCodes.TYPE_AUTH_ROLE` |
| Membership | `HUMAN → AUTH_ROLE` via `AUTH.MEMBER_OF` | `AuthRoleRelationStore.createMembership` |
| HUMAN action grant | `AUTH_ROLE → target Node` via `AUTH.GRANTS_ACTION` + attr `actionId` | `AuthRoleService.grantAction` |
| App request / grant | `APP.REQUESTS_ACTION` / `APP.GRANTS_ACTION` | `AppAuthorizationService`, `FrameworkActionAuthorization` |
| Platform declarer | Always `PLATFORM_NODE_ID` on memberships/grants | Relation store + evaluator joins |

Contracts: ADR-0005, ADR-0008, `docs/ARCHITECTURE_BASELINE.md` §§3–6.

### Invocation path

1. `POST /gate/invoke` → `RelationBasedInvocationSecurity.authenticateAndAuthorize`
2. Validate required principals (SERVICE / HUMAN / delegated) independently
3. If Manifest `authorization=REQUIRED` → `FrameworkActionAuthorization.authorize`
4. HUMAN: active identity + effective `AUTH.MEMBER_OF` + effective `AUTH.GRANTS_ACTION` (exact target + action) + platform declarer
5. SERVICE: trusted App Manifest + effective `APP.GRANTS_ACTION` linked to matching request + no active `APP.SUSPENDED`
6. Dual-principal: both paths independent; neither substitutes
7. ALLOW/DENY → `AuthorizationDecisionAuditRepository` before dispatch; audit failure fails closed

Business / org / record checks stay on the **target Node** (ADR-0008; Organization DataScope is separate per ADR-0044 — `listAllowedUnits` does not consult `AUTH.MEMBER_OF`).

### Administration path

- Gate actions on `SYS/AUTH`, `SYS/PLATFORM`, `SYS/PLUGIN`, `SYS/SECRET`
- Handlers → Auth/Plugin/Secret services gated by `PlatformAdministratorGuard.requireHumanAdministrator`
- Bootstrap seeds Platform Admin exact grants via `ensurePlatformAdministratorActionGrant`

## 2. Framework-global vs App-owned business roles

### Framework-global (reserved catalog)

| Role | Key | Enforcement |
|---|---|---|
| Platform Administrator | `platform-administrator` | Membership required for privileged ops; last permanent membership; historical admins non-archivable |
| Developer | `platform-developer` | Catalog identity only; **no bootstrap grants**; existence conveys no permission |

Source: `platform-role-catalog.json`, `PlatformRoleCatalogRegistrar`. Archive/update blocked via catalog membership.

### Admin-created AUTH_ROLE (capability RBAC)

`AuthRoleService.createRole` lets a Platform Admin create additional PLATFORM-owned `AUTH_ROLE` Nodes and grant them **non–platform-admin-target** Gate actions. These are Framework relation-backed capability roles, **not** App business roles, and **not** catalog reserved identity roles.

### App-owned business roles

- Not `AUTH_ROLE` / not in `fw_platform_role_catalog_entry`
- Live in App/plugin domain (e.g. Organization Member + DataScope; ADR-0044)
- Framework exact-action grants do **not** replace org/tenant/record checks

### Boundary enforcement

| Boundary | Where |
|---|---|
| Admin-only privileged mutations | `PlatformAdministratorGuard` (HUMAN only) |
| Exact capability at Gate | `FrameworkActionAuthorization` |
| Platform-owned grant create | `AuthRoleService.grantAction` → `isPlatformOwnedAdminTarget` (PLATFORM/AUTH/PLUGIN/SECRET) |
| Handler defense-in-depth | Auth/App/Plugin/Secret services re-check admin |
| Reserved Node lifecycle | `NodeService` catalog / reserved guards |
| App request ≠ grant | `AppAuthorizationService` + Manifest binding |

## 3. Gaps closed in ADR-0159

| ID | Finding | Resolution |
|---|---|---|
| G1 | `grantAction` only reserved PLATFORM target | Widened to PLATFORM/AUTH/PLUGIN/SECRET |
| G2 | No dedicated audit artifact | This document + ADR-0159 |
| G3 | ADR-0005 vs `createRole` wording | ADR-0005 amendment: capability RBAC vs catalog vs App roles |
| G4 | Developer grant negative coverage | Parameterized unit tests for all admin targets |
| G5 | Test matrix incomplete for item #2 | See §4 |

## 4. Test matrix

| Area | Evidence |
|---|---|
| Dual-principal Gate + validity | `HumanGateIntegrationTest`, `NodeCrudPostgresTest`, `FrameworkActionAuthorizationTest` |
| App vs HUMAN independence | Unit + Gate integration |
| Platform Admin continuity | `PlatformAdministratorContinuityPostgresTest` |
| PLATFORM/AUTH/PLUGIN/SECRET grants to non-admin | `AuthRoleServiceTest.platformOwnedAdminActionsAreReservedForPlatformAdministrator` |
| Helper coverage | `AuthRoleServiceTest.isPlatformOwnedAdminTargetCoversBootstrapAdminNodesOnly` |
| Catalog non-archive | `NodeCrudPostgresTest` |
| Org DataScope ≠ AUTH_ROLE | ADR-0044; Organization directory path does not join `AUTH.MEMBER_OF` |

Stable deny reasons for dual-principal: `HUMAN_ACTION_GRANT_MISSING`, `APP_ACTION_GRANT_MISSING`.

## 5. Verdict

Item #2 is **DONE** when this audit, ADR-0159, the widened grant restriction, and the named unit tests are on `main` with green CI. Production deployment remains unauthorized.
