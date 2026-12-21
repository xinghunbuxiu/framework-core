# ADR-0083: Event Center — revision-guarded subscription update

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0042, ADR-0068, ADR-0070, ADR-0078–0082

## 背景

ADR-0042 交付了 `event.subscription.create|get|list|disable`，无 update。
运维无法在不禁用/重建的情况下修改 `displayName` 或 `consumerRef`。
其他一等 LOCAL 目录已暴露 revision-guarded update（ADR-0076–0082）；
Event 订阅是剩余缺口。

## 决定

1. 开放 `event.subscription.update`（EXTERNAL；客户端认证 + 授权）。
2. 输入（仅 ACTIVE，revision-guarded）：
   - 必填：`subscriptionId`、`consumerRef`、`displayName`、`expectedRevision`
3. Host `EventOutboxAccess.updateSubscription(subscriptionId, consumerRef,
   displayName, expectedRevision)` 成功时递增 revision；revision/status 不匹配时冲突。
4. `eventTypeId` 与 `subscriptionId` 保持不可变；投递账本行保留同一
   `subscriptionId`（`consumerRef` 变更仅作用于后续 fan-out）。

## 非目标

- 更改已有订阅上的 `eventTypeId`
- 在 `consumerRef` 变更时改写历史投递行
- 通配匹配或优先级

## 后果

- 订阅元数据在乐观并发下可变更。
- 全部一等 LOCAL 目录面现已暴露 revision-guarded update。
