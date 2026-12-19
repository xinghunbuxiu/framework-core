# ADR-0079: Workflow — revision-guarded definition update

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0047, ADR-0076, ADR-0078

## 背景

ADR-0047 交付了 `workflow.definition.list|get|create|disable`，无 update。
运维无法在不禁用/重建的情况下重命名 ACTIVE 定义。Messaging 与 Scheduler
已填补同类目录缺口；workflow 需要对显示元数据采用相同的乐观并发 update。

## 决定

1. 开放 `workflow.definition.update`（EXTERNAL；客户端认证 + 授权）。
2. 输入（仅 ACTIVE，revision-guarded）：
   - 必填：`definitionId`、`displayName`、`expectedRevision`
3. Host `WorkflowDefinitionAccess.update(definitionId, displayName, expectedRevision)`
   成功时递增 revision；revision/status 不匹配时冲突。
4. 实例账本行保留同一 `definitionId`；重命名不改写历史实例。

## 非目标

- BPMN/步骤图变更
- 更改 `definitionId`
- 超出 LOCAL 完成的引擎语义

## 后果

- 定义显示名在乐观并发下可变更。
- 模式对齐 ADR-0076/0078 目录 update。
