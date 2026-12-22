# ADR-0144: Reporting 导出可选落盘 Storage

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0135, ADR-0039

## Context

ADR-0135 非目标含 Storage 落盘；跨插件矩阵将其标 NOT WIRED。现要求补齐最小接线。

## Decision

1. 当 `params.persistStorage=true` 时，导出成功后将制品字节 `put` 到 `framework.storage.object`。
2. 须 Storage 插件 ACTIVE；否则 fail-closed。
3. `params.storageObjectId`（可选，默认 `rpt.`+exportId 经 sanitize）、`ownerAppCode`（默认 `io.framework.reporting`）、`providerId`（可选默认 provider）。
4. `artifact_json` 增加 `storageObjectId`；仍保留 `contentBase64`。
5. **非目标**：短时下载链接、跨 Provider 迁移、大文件流式。

## Consequences

- Reporting→Storage 从 NOT WIRED 变为 PARTIAL（opt-in）。
