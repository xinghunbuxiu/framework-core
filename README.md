# Framework Core

Clean implementation of the Framework Core platform. No legacy application code is copied into this repository.

## Technology baseline

- Java 17
- Spring Boot 3.3.5
- PostgreSQL 16
- Flyway
- jOOQ
- Testcontainers for PostgreSQL integration tests

## Current delivery: Node CRUD

REST base path: `/api/core/nodes`

- `POST /` — create a Node
- `GET /{id}` — read a Node
- `PUT /{id}` — update name/description using optimistic revision
- `DELETE /{id}?expectedRevision=n` — tombstone a Node
- `GET /` — paginated list with parent/type/status filters

Generic update deliberately does not change Node identity, type, owner or tree placement. Lifecycle transitions are not CRUD. Delete is logical; active children block deletion.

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
