# ADR-0136: AI 本地 Provider 输出

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0056, ADR-0063

## Context

ADR-0063 将调用 ACCEPTED 直接标 COMPLETED（无 output）。批次 C 要求真实 Provider 副作用或诚实 BLOCKED。

## Decision

1. 调用表增加 `output_json` / `last_error`。
2. `LocalAiProvider`：仅当模型 `providerRef` 以 `local:` 开头时生成可验证 echo 输出（含 `backend`/`echo`/`usage`）；
   其他 providerRef → fail-closed BLOCKED（不得伪造 LLM 响应）。
3. Runner 必须先 `complete` 再 `markCompleted(..., outputJson)`；失败 → `markFailed`。
4. **非目标**：外部 LLM API、流式、Token 计费、Secret 凭证、Tool Calling。

## Consequences

- ADR-0063 noop 被本决策取代；local echo 证明链路，不代表生产模型已接通。
