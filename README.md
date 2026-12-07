# Framework Core

Clean implementation of the Framework Core platform. No legacy application code is copied into this repository.

## Technology baseline

- Java 17
- Spring Boot 3.3.5
- PostgreSQL 16
- Flyway
- jOOQ
- Testcontainers for PostgreSQL integration tests

## Platform bootstrap

Application startup idempotently creates the reserved `SYS/PLATFORM` NodeType and the single active platform root Node. Their reserved IDs are stable; the bootstrap fails fast if those IDs already contain conflicting records.

## Node API

REST base path: `/api/core/nodes`

- `POST /` — create a Node (initial status: `PENDING`)
- `GET /{id}` — read a Node
- `PUT /{id}` — update name/description using optimistic revision
- `DELETE /{id}?expectedRevision=n` — tombstone a Node
- `GET /` — paginated list with parent/type/status filters

Generic update does not change Node identity, type, owner or tree placement. Lifecycle transitions are not CRUD. Delete is logical and is rejected while another non-tombstoned Node refers to it as parent or owner.

## NodeType API

REST base path: `/api/core/node-types`

- `POST /` — register an `APP.*` NodeType; registering Node must be active
- `GET /{id}` — read a NodeType
- `PUT /{id}` — update name, description and JSON rules with optimistic revision
- `DELETE /{id}?expectedRevision=n` — retire a NodeType (logical retirement)
- `GET /` — paginated list with namespace/status filters

NodeType identity (`namespace` + `code`) and registrar are immutable. Updating `attributesSchema` increments `schemaVersion`; other metadata changes do not. Retired types cannot be updated or used to create new Nodes. The platform-reserved `SYS/PLATFORM` type is not creatable through this application API.

## Run

Set `DATABASE_URL`, `DATABASE_USERNAME`, and `DATABASE_PASSWORD`, then run:

```bash
mvn spring-boot:run
```

Run unit and PostgreSQL integration tests:

```bash
mvn verify
```

The integration tests require Docker.
