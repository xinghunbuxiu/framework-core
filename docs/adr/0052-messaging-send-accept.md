# ADR-0052: Messaging — durable send accept ledger

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0046

## Context

ADR-0046 shipped channel catalog CRUD only. Apps need a durable “message accepted”
evidence before provider adapters (SMTP/SMS/push) exist, mirroring Event outbox accept.

## Decision

1. Keep ownership on `io.framework.messaging` / `CHANNEL` Gate + SPI
   `framework.messaging.channel` (expand contract in place).
2. Host table `fw_plugin_messaging_message`:
   - `message_id`, `channel_id`, opaque `recipient_ref`, optional `subject`,
     `body_json`, `status` ACCEPTED | FAILED, `revision`, timestamps
3. Gate `messaging.message.send`:
   - require ACTIVE channel
   - append ACCEPTED row; return `{ accepted, messageId, channelId, status }`
   - do **not** call external providers
4. Gate `messaging.message.get` by `messageId`.
5. Process-local LOCAL delivery runner is ADR-0059; ACCEPTED is no longer terminal
   while the messaging plugin is ACTIVE.

## Non-goals

- SMTP/SMS/push SDKs, templates, retries, DLQ UI
- Coupling to Event Center outbox

## Consequences

- Apps can record intent-to-send without installing providers.
- Provider adapters can later transition ACCEPTED → DELIVERED/FAILED.
