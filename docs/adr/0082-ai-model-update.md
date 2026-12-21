# ADR-0082: AI — revision-guarded model update

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0050, ADR-0076, ADR-0078, ADR-0079, ADR-0080, ADR-0081

## 背景

ADR-0050 交付了 `ai.model.list|get|create|disable`，无 update。运维
无法在不禁用/重建的情况下修改显示名或 provider 绑定。本决策与
reporting（ADR-0081）一并关闭一等目录最后的 `update` 缺口。

## 决定

1. 开放 `ai.model.update`（EXTERNAL；客户端认证 + 授权）。
2. 输入（仅 ACTIVE，revision-guarded）：
   - 必填：`modelId`、`displayName`、`providerRef`、`expectedRevision`
3. Host `AiModelAccess.update(modelId, displayName, providerRef, expectedRevision)`
   成功时递增 revision；revision/status 不匹配时冲突。
4. 调用账本行保留同一 `modelId`；重命名/更换 provider 不改写历史。

## 非目标

- 在线推理引擎凭证或路由
- 更改 `modelId`

## 后果

- 模型目录元数据在乐观并发下可变更。
- 全部一等 LOCAL 目录插件现已暴露 revision-guarded update。
