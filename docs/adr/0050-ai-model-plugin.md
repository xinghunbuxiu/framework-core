# ADR-0050: AI — model catalog first slice

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0001, PLUGIN_ECOSYSTEM_PLAN AI

## Context

Apps need a Framework-owned AI model catalog with provider references. Inference/chat
engines must stay out of Core until a concrete provider ADR exists.

## Decision

1. First-party plugin `io.framework.ai` contributes `APP.io.framework.ai/MODEL`.
2. Host table `fw_plugin_ai_model`:
   - `model_id`, `display_name`, `provider_ref` VARCHAR(200) NOT NULL
   - `status` ACTIVE | DISABLED, `revision`, timestamps
3. Exclusive SPI `framework.ai.model` / `1.0.0` → owner `io.framework.ai`,
   ACTIVE-only register.
4. Gate actions: `ai.model.list|get|create|disable` (update: ADR-0082; invoke accept in ADR-0056).

## Non-goals

- Inference, streaming chat, embedding pipelines, or provider SDKs
- Porting monolith AI schemas

## Consequences

- Model catalog is opt-in via plugin install; inference remains a later ADR.
