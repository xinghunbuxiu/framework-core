# ADR-0046: Messaging — channel catalog first slice

- Status: Accepted
- Date: 2026-12-17
- Decision owners: Framework Core
- Relates to: ADR-0001, PLUGIN_ECOSYSTEM_PLAN Messaging

## Context

Apps need a Framework-owned messaging channel catalog (email/SMS/in-app/push metadata).
Delivery engines and provider adapters must not be pulled into Core product surface.

## Decision

1. First-party plugin `io.framework.messaging` contributes `APP.io.framework.messaging/CHANNEL`.
2. Host table `fw_plugin_messaging_channel`:
   - `channel_id` VARCHAR(128) PK
   - `channel_kind` EMAIL | SMS | IN_APP | PUSH
   - `display_name`, `status` ACTIVE | DISABLED, `revision`, timestamps
3. Exclusive SPI `framework.messaging.channel` / `1.0.0` → owner `io.framework.messaging`,
   ACTIVE-only register.
4. Gate actions: `messaging.channel.list|get|create|disable` (update: ADR-0078; send accept in ADR-0052).

## Non-goals

- Send/delivery engines, provider SDKs, templates, or outbox coupling
- Porting monolith messaging schemas

## Consequences

- Channel catalog is opt-in via plugin install; send remains a later ADR.
