# ADR-0078: Messaging — revision-guarded channel update

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0046, ADR-0076

## 背景

ADR-0046 交付了 `messaging.channel.list|get|create|disable`，无 update。
运维无法在不禁用/重建的情况下重命名 ACTIVE 通道。Scheduler 已在 ADR-0076
填补同类缺口；messaging 需要对显示元数据采用相同的乐观并发 update。

## 决定

1. 开放 `messaging.channel.update`（EXTERNAL；客户端认证 + 授权）。
2. 输入（仅 ACTIVE，revision-guarded）：
   - 必填：`channelId`、`displayName`、`expectedRevision`
3. `channelKind` 在 create 后不可变（账本消息已绑定通道；改 kind 会静默重定义投递语义）。
4. Host `MessagingChannelAccess.update(channelId, displayName, expectedRevision)`
   成功时递增 revision；revision/status 不匹配时冲突。

## 非目标

- 更改 `channelKind` 或 `channelId`
- 在通道行上绑定外部 SMTP/SMS 凭证

## 后果

- 通道显示名在乐观并发下可变更。
- 模式对齐 ADR-0076 scheduler job update（kind/cron 等字段按领域不同）。
