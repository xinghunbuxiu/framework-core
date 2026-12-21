# ADR-0054: Search — durable query accept ledger

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0048

## Context

ADR-0048 shipped index catalog CRUD only. Apps need a durable “query accepted”
evidence before a full-text provider exists, mirroring Messaging/Workflow accept ledgers.

## Decision

1. Keep ownership on `io.framework.search` / `INDEX` Gate + SPI
   `framework.search.index` (expand contract in place).
2. Host table `fw_plugin_search_query`:
   - `query_id`, `index_id`, `query_json`, `status` ACCEPTED | FAILED,
     `revision`, timestamps
3. Gate `search.query.accept`:
   - require ACTIVE index
   - append ACCEPTED row; return `{ accepted, queryId, indexId, status }`
   - do **not** invoke Elasticsearch/OpenSearch or return hits
4. Gate `search.query.get` by `queryId`.
5. Process-local LOCAL completion runner is ADR-0061; ACCEPTED is no longer terminal
   while the search plugin is ACTIVE.

## Non-goals

- Document ingest, analyzers, ranking, hit payloads
- Coupling to Storage or Event Center

## Consequences

- Apps can record intent-to-query without installing a search engine.
- A later provider can attach hits and transition ACCEPTED → COMPLETED/FAILED.
