# ADR-0081: Reporting — revision-guarded report update

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0049, ADR-0076, ADR-0078, ADR-0079, ADR-0080

## 背景

ADR-0049 交付了 `reporting.report.list|get|create|disable`，无 update。
运维无法在不禁用/重建的情况下重命名 ACTIVE 报表。目录 update 已在
scheduler/messaging/workflow/search 建立。

## 决定

1. 开放 `reporting.report.update`（EXTERNAL；客户端认证 + 授权）。
2. 输入（仅 ACTIVE，revision-guarded）：
   - 必填：`reportId`、`displayName`、`expectedRevision`
3. Host `ReportingReportAccess.update(reportId, displayName, expectedRevision)`
   成功时递增 revision；revision/status 不匹配时冲突。
4. 导出账本行保留同一 `reportId`；重命名不改写历史。

## 非目标

- 模板/渲染引擎变更
- 更改 `reportId`

## 后果

- 报表显示名在乐观并发下可变更。
