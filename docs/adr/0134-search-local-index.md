# ADR-0134: Search 本地文档索引与真实查询 hits

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0054, ADR-0061

## Context

ADR-0061 将查询 ACCEPTED 直接标 COMPLETED（空 hits）。批次 C 要求可验证的真实检索，
或明确 BLOCKED；不得用空转冒充生产能力。

## Decision

1. **文档表** `fw_plugin_search_document`；Gate `search.document.upsert|delete|list`。
2. **查询结果** `result_json` / `last_error` 落在 `fw_plugin_search_query`。
3. **本地执行器** `SearchQueryExecutor`：对文档 `body_json` 做大小写不敏感子串匹配
   （`queryJson.q|text|query`）；返回 `{backend:local,q,total,hits[]}`。
4. Runner 必须先执行检索再 `markCompleted(..., resultJson)`；失败 → `markFailed`。
5. **非目标**：Elasticsearch/OpenSearch、分词/排序/权限过滤、索引重建管道。

## Consequences

- ADR-0061 noop 被本决策取代；local backend 可证明链路，不代表生产搜索引擎已接通。
