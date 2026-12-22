# ADR-0154: Reporting 导出取消与短时下载预签名

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0135, ADR-0144

## Context

整改要求大型报表取消/超时、导出进入 Storage 生命周期与短时下载。进度条与执行超时仍未做。

## Decision

1. Gate `reporting.export.cancel`：仅 `ACCEPTED` → `FAILED`，`lastError=CANCELLED`，须 `expectedRevision`。
2. `params.persistStorage=true` 且 `downloadPresignSeconds`∈1..3600 时，落盘后调用 Storage `presignGet`，制品增加 `downloadUrl` / `downloadExpiresAtEpochSeconds`。
3. **非目标**：进度百分比、Runner 执行超时硬杀、任意 SQL 模板、行级 DataScope 自动过滤（仍靠 ADR-0140 opt-in `unitId`）。

## Consequences

- 卡住的 ACCEPTED 可取消；opt-in 短链下载可验证；超时/进度仍 OUT OF V1。
