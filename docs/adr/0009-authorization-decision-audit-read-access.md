# ADR-0009: Authorization Decision Audit Read Access

- Status: Accepted
- Date: 2026-12-11
- Scope: Read authorization for `fw_authz_decision_event`

## Context

ADR-0008 established an application-level append-only authorization decision event stream, but left its application query/export interface and reader authorization model undefined. An event may contain both HUMAN and App identities for a dual-principal invocation. A reader must not gain visibility over another principal's activity merely because both identities participated in one request.

Apps are registered Framework principals. Their authorization-decision activity belongs to the App Node, not to an individual SERVICE identity, App Instance, or client credential.

## Decision

### 1. Reader classes and row scope

The audit read boundary has exactly three reader classes:

| Reader | Permitted event rows |
|---|---|
| Platform Administrator HUMAN | All authorization decision events |
| Ordinary HUMAN | Events where `human_node_id` equals the authenticated HUMAN Node ID |
| App / SERVICE | Events where `app_node_id` equals the authenticated App Node ID |

The caller's identity is derived only from the validated Gate authentication context. A request parameter, URL segment, filter, or body field must never select or override the caller's HUMAN or App identity.

Platform Administrator status is established by the existing `PlatformAdministratorGuard` and its effective membership check against the reserved Platform Administrator role. It is not inferred from a caller-supplied role name, App declaration, or Node ID.

An App reader is authenticated through its SERVICE credential. The App Node ID is taken from the validated service-token context, whose App/Instance/Identity relation chain has already been checked. Different instances, service identities, and credentials belonging to the same App share the App's audit visibility. They do not receive access to another App's events.

### 2. Dual-principal events

A dual-principal invocation produces one event containing both `human_node_id` and `app_node_id`.

That event is visible to the matching HUMAN through the HUMAN predicate and to the matching App through the App predicate. This is two independent ownership matches, not delegation: neither principal can query events belonging only to the other principal.

The initial read contract returns only events matching the authenticated reader's permitted row predicate. It does not accept an arbitrary principal selector and does not implement cross-principal search.

### 3. Query constraints

The read implementation must:
- apply the reader predicate in the database query itself, before pagination;
- use a stable ordering by `evaluated_at DESC, id DESC`;
- use bounded pagination with an explicit maximum page size;
- allow only non-authoritative filters that narrow the caller's already-authorized result set, such as target Node, action ID, decision, reason code, time range, and correlation ID;
- never treat a filter as a grant of access;
- avoid returning credentials, tokens, request bodies, or arbitrary context attributes, none of which are stored in this event table;
- use jOOQ for persistence access and keep authorization decisions in the Auth service boundary.

The query contract is a read-only audit view. It does not provide event update, delete, purge, or retention controls. Export is not implied by list/read access and requires a separate operational requirement and authorization decision.

### 4. Authentication and authorization behavior

A HUMAN-only read requires a validated HUMAN principal. An App-only read requires a validated SERVICE principal with a resolved App Node. A dual-principal request is not needed to read audit records; each principal may query its own matching events independently.

Platform Administrator full-platform access is available only to a validated HUMAN principal that passes `PlatformAdministratorGuard`. A SERVICE token cannot act as a Platform Administrator, even if its App is platform-owned.

Unauthenticated requests are rejected. Authenticated principals with no matching events receive an empty result, not a broader fallback query. Missing or malformed App identity in a SERVICE context is a denied request, not an unscoped query.

## Consequences

- Audit visibility follows the principal that owns the activity: HUMAN identity for HUMAN activity and App Node for App activity.
- Dual-principal events can be independently visible to both participants without granting either participant global audit access.
- Platform Administrator has an explicit, separately guarded platform-wide audit role.
- The database query is the enforcement point for row scope; filtering results after fetching a global page is not acceptable.
- This ADR does not define a generic audit export, retention duration, purge process, or database-level immutability.
