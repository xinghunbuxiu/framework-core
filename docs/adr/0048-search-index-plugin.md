# ADR-0048: Search — index catalog first slice

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0001, PLUGIN_ECOSYSTEM_PLAN Search

## Context

Apps need a Framework-owned search index catalog. Indexing/query engines must stay out of
Core until a concrete provider ADR exists.

## Decision

1. First-party plugin `io.framework.search` contributes `APP.io.framework.search/INDEX`.
2. Host table `fw_plugin_search_index`:
   - `index_id`, `display_name`, `status` ACTIVE | DISABLED, `revision`, timestamps
3. Exclusive SPI `framework.search.index` / `1.0.0` → owner `io.framework.search`,
   ACTIVE-only register.
4. Gate actions: `search.index.list|get|create|disable` (update: ADR-0080; query accept in ADR-0054).

## Non-goals

- Full-text engines, Elasticsearch/OpenSearch adapters, or document ingest
- Porting monolith search schemas

## Consequences

- Index catalog is opt-in via plugin install; query/index engines remain later ADRs.
