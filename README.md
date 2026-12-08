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

- `POST /` — create a Node (initial status: `PENDING`); optional initial `attributes` are validated against its NodeType schema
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

## Node attributes

One `fw_node_attr` row per Node stores the complete attribute document as JSONB. Node creation and platform bootstrap create the row; V2 migration backfills existing Nodes. No per-key rows or default GIN index are used.

- `GET /api/core/nodes/{nodeId}/attributes` — read
- `PUT /api/core/nodes/{nodeId}/attributes` — replace the full document with `attributes` and `expectedVersion`
- `PATCH /api/core/nodes/{nodeId}/attributes` — JSON Merge Patch with `patch` and `expectedVersion`
- `DELETE /api/core/nodes/{nodeId}/attributes?expectedVersion=n` — clear to an empty object, subject to the Type schema
- `POST /api/core/node-attributes:batch-get` — batch read (1–200 Node IDs)

Every write validates the resulting JSON object against the owning NodeType's JSON Schema (Draft 2020-12). Undefined properties are rejected when the schema disallows additional properties. Writes use optimistic `version` checks. NodeType schema updates are rejected if they would invalidate attributes already stored on live Nodes; schema updates and attribute writes serialize on the NodeType row to avoid races.

## Node relations

`fw_node_relation` stores directed, non-tree Node-to-Node relations. Tree placement remains in `fw_node.parent_node_id`; a relation does not grant permissions. No separate relation-type table is used: the source NodeType declares allowed outgoing relation rules.

Example `relationRules`:

```json
{
  "outgoing": [
    {
      "type": "DEPENDS_ON",
      "targetTypes": ["APP.demo/RESOURCE"],
      "cardinality": "MANY_TO_MANY",
      "uniqueness": "GLOBAL",
      "acyclic": true,
      "allowSelf": false
    }
  ]
}
```

- Cardinality: `ONE_TO_ONE`, `ONE_TO_MANY`, `MANY_TO_MANY`
- Uniqueness: `GLOBAL` (relation type + source + target), `PER_DECLARER` (also includes declarer), `PER_SOURCE` (relation type + source)
- Lifecycle: `ACTIVE`, `SUSPENDED`, `REVOKED`, `EXPIRED`; revoked and expired records are terminal and retained
- Effective means ACTIVE, within its validity window, and both endpoint Nodes are ACTIVE
- Due relations are transitioned to EXPIRED transactionally before create/read/list operations, releasing their live uniqueness key

REST base path: `/api/core/node-relations`

- `POST /` — create, after source NodeType outgoing-rule validation
- `GET /{id}` — read including computed `effective`
- `PUT /{id}` — update validity end time with optimistic revision
- `DELETE /{id}?expectedRevision=n` — revoke without physical deletion
- `POST /{id}/suspend` and `POST /{id}/activate` — lifecycle transitions
- `GET /` — paginated filters by source, target, relation type and status

Relation creation locks endpoint Nodes in UUID order before cardinality/cycle checks to serialize competing writes. The database enforces live uniqueness with a partial unique index.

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
