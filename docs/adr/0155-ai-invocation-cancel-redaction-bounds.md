# ADR-0155: AI 调用取消、Prompt 脱敏与输入边界

- Status: Accepted
- Date: 2026-12-22
- Decision owners: Framework Core
- Relates to: ADR-0136

## Context

整改要求流式/取消/Schema 限制、密钥经 Secret、日志脱敏 Prompt/响应。v1 Provider 仍为 `local:` echo；外部 LLM 未接通。

## Decision

1. Gate `ai.invocation.cancel`：仅 `ACCEPTED` → `FAILED`，`lastError=CANCELLED`，须 `expectedRevision`。
2. Accept：顶层 input 字符串字段 ≤ 4000 字符（与 LocalAiProvider 截断一致）；`plugin.json` 约束 prompt/text/q/message。
3. Runner 失败日志与 `last_error` 经 `DiagnosticRedaction` 脱敏（Bearer/URI/prompt 字段）。
4. **非目标 / BLOCKED**：外部 LLM Adapter、流式、Tool Calling、预算配额、密钥轮换专属 UI。`providerRef` 非 `local:` 仍 FAILED+BLOCKED。

## Consequences

- 本地取消与输入边界可验证；外部 LLM 不得标 DONE。
