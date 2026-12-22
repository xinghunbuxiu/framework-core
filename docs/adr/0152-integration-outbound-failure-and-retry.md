# ADR-0152: Integration 出站失败分类与单次执行策略

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0034, ADR-0119, ADR-0128

## Context

整改要求对网络失败、超时、限流与第三方 5xx 定义稳定错误映射与重试策略，且非幂等请求不得盲目重试。当前 `sync.execute` / `connection.invoke` 均为单次 `HttpClient.send`，无进程内重试。

## Decision

1. **失败分类**（稳定字符串，写入异常消息前缀或 Sync `responseJson.failureKind`）：
   - `TIMEOUT` / `DNS` / `NETWORK` / `INTERRUPTED` / `INVOKE`（无 HTTP 响应时）
   - `RATE_LIMITED`（429）、`UPSTREAM_5XX`、`UPSTREAM_4XX`、`UPSTREAM_OTHER`（有 HTTP 状态时）
2. **脱敏**：对外错误文案经 redact，去掉绝对 URI 与 `Bearer …` 材料；Gate 响应仍不回显 Secret。
3. **重试策略（v1）**：Framework **不**在 `invoke`/`execute` 内自动重试。
   - 传输失败（无响应）：抛出后 Sync 保持 `ACCEPTED`，调用方可再调 `sync.execute`；**App 对非幂等 method 不得盲目重试**。
   - 有 HTTP 状态：按 2xx→`COMPLETED`，否则→`FAILED` 并写 `failureKind`；重跑须新 `jobId`（或 `sync.fail` 后新 accept）。
4. **Sync 模式（诚实边界）**：v1 仅为「单 job 单次 execute」；全量/增量、水位线、分页、部分失败聚合、取消传播、结果统计 **OUT OF V1**。
5. **凭证与所有权**：凭证仅经 opaque `secretRef` + `assertUsableByOwnerApp`；出站目标受 ADR-0128 SSRF 约束。

## Consequences

- 运维可按 `failureKind` / `http.rest[KIND]` 定位；自动退避重试与 Sync 水位线仍未做。
