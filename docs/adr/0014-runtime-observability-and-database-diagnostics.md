# ADR-0014: Runtime Observability and Restricted Database Diagnostics

- Status: Accepted
- Date: 2026-12-13
- Scope: Framework-owned runtime events, request correlation, protected observability reads, and read-only database diagnostics

## Context

The Framework already records authorization decisions in `fw_authz_decision_event` and successful relation mutations in `fw_node_relation_audit_event`. These records are not a complete operational log. Authentication can fail before the authorization evaluator runs; HTTP/MCP failures, unexpected exceptions, and request duration are not represented consistently. Existing correlation IDs connect some Gate/MCP authorization events, but do not yet establish one request lifecycle from transport entry through authentication, dispatch, handler execution, and response.

Operators also need to inspect the live database state when diagnosing a deployment. Giving a console or MCP caller arbitrary SQL access would expose credentials and private data and would turn an observability feature into a database administration surface.

## Decisions

### 1. Keep event classes distinct

The observability model has three distinct data classes:

1. **Security and business audit**: existing authorization decisions and relation mutations remain authoritative records of protected decisions and state changes. New identity/credential lifecycle audit events must be added at their owning service boundary where they are not already recorded.
2. **Runtime events**: structured operational events for request lifecycle, authentication rejection, Gate/MCP dispatch failure, unexpected exceptions, and service health transitions. These events explain execution; they do not replace the audit records above.
3. **Database diagnostics**: a bounded snapshot of database connectivity, Flyway migration state, allowlisted schema metadata, and aggregate Framework domain counts. It is not a SQL console and does not return row contents from credential, session, token, or arbitrary business tables.

A single UI may present these data classes together, but the persistence contracts and authorization rules remain explicit.

### 2. Runtime event envelope

A runtime event may contain only:
- event ID;
- event type and severity;
- UTC occurrence time;
- correlation ID and, where available, parent correlation ID;
- component and operation identifiers;
- outcome and stable reason/error code;
- HTTP status and elapsed duration when applicable;
- validated principal identifiers (HUMAN Node, App Node, SERVICE Identity Node) when available;
- a bounded, sanitized diagnostic message.

It must not persist bearer tokens, refresh tokens, client secrets, passwords, Authorization headers, cookies, raw request/response bodies, arbitrary input JSON, or unfiltered exception messages that may contain secrets. Stack traces belong in restricted server logs, not in the queryable event payload. Error messages returned to clients must not be copied blindly into persisted events.

### 3. Correlation lifecycle

The HTTP request boundary creates a UUID correlation ID when one is not supplied. A supplied ID must parse as a UUID and must be bounded to one request; invalid values are rejected rather than silently replaced. The ID is returned as `X-Correlation-ID` and propagated through Gate invocation and the MCP adapter. The same ID is attached to authorization audit events and runtime events for the request.

Nested work may use a distinct event ID but retains the originating correlation ID. Correlation IDs are identifiers, not authentication or authorization proof.

### 4. Authentication failure capture

Authentication failures must be recorded at the authentication boundary, including failures that happen before `FrameworkActionAuthorization`. Record only the attempted authentication mechanism, stable failure code, request route/operation, correlation ID, time, and source metadata that has been explicitly approved for collection. Never record submitted credentials or token material.

Failure recording must not mask the original authentication response. If the event store is unavailable, the authentication result remains the original result; a safe server-side logger records that observability persistence failed. Authorization decision audit retains its existing fail-closed behavior because it is part of the authorization decision contract.

### 5. Protected reads

Runtime event and audit reads are exposed only through registered protected Gate actions. The authenticated principal is derived from the validated context, never from caller-supplied identity fields.

- Platform Administrator HUMAN may read platform-wide operational events and audit records.
- Ordinary HUMAN may read only events explicitly attributable to that HUMAN; no global system diagnostics.
- App/SERVICE may read only its own App-scoped events where an App-facing read contract is explicitly registered; it cannot read platform runtime events or database diagnostics.
- Database diagnostics are Platform Administrator HUMAN-only.

All list queries apply reader scope in SQL before pagination, use stable ordering, and enforce bounded page sizes and time windows. Reading protected observability data is itself auditable. No write, delete, purge, export, or arbitrary query operation is implied.

### 6. Database diagnostic allowlist

The initial database diagnostic surface is limited to:
- connection/transactional health result without connection strings or credentials;
- Flyway applied migration versions and success state;
- allowlisted table/index names and aggregate row counts for selected Framework-owned tables;
- aggregate counts by NodeType/status and relation type/status;
- database version and server time.

It must not expose table row contents, column values, secrets, token/session records, environment variables, connection URLs, SQL text, query plans, or arbitrary table selection. Diagnostic queries are implemented as fixed jOOQ queries and tested against PostgreSQL. No caller-provided SQL is accepted.

### 7. Retention and operational failure

Runtime events require an explicit retention policy before automated deletion is implemented. Until that policy is accepted, the system must not silently purge records. Event persistence failure must not prevent normal business requests except where an existing security audit contract already requires fail-closed behavior. Server logs remain the fallback signal for persistence failures.

## Implementation sequence

1. Introduce the runtime event schema/repository and a request correlation filter.
2. Instrument authentication rejection and Gate request outcomes without persisting secrets or request bodies.
3. Add Platform-Administrator-protected Gate read actions with SQL-enforced scope and bounded filters.
4. Add fixed, read-only database diagnostic actions for Platform Administrators.
5. Add the test console observability views, correlation lookup, and sanitized diagnostic export/copy.
6. Add PostgreSQL integration tests for correlation continuity, authentication failure capture, scope isolation, read auditing, diagnostic allowlists, and persistence-failure behavior.

A design or schema alone is not implementation completion. Each step is DONE only after focused tests, full CI on `main`, and implementation-ledger reconciliation.
