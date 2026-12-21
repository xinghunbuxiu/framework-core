# ADR-0133: Workflow 最小执行引擎

- Status: Accepted
- Date: 2026-12-21
- Decision owners: Framework Core
- Relates to: ADR-0053, ADR-0060

## Context

ADR-0060 的 `WorkflowCompletionRunner` 将 ACCEPTED 直接标为 COMPLETED（noop）。
批次 B 要求至少可验证的顺序节点、条件分支与人工任务，并产生真实执行账本。

## Decision

1. **图模型**（`graph_json`）：节点类型 `START` / `END` / `PASS` / `HUMAN` / `XOR`；
   边可带 `when.path` + `when.equals`（XOR）。默认图为 START→END。
2. **版本快照**：启动实例时复制 `graph_json` + `graph_version`；运行使用快照，不受后续定义更新影响。
3. **状态机**：`ACCEPTED → RUNNING → WAITING|COMPLETED|FAILED`；`claimRunning` 领取租约。
4. **执行**：`WorkflowExecutionEngine` 走图并写入 `fw_plugin_workflow_step`；
   `PASS.actionId` 可选经 `EventGateInvoker`；`HUMAN` 创建 OPEN task 并 WAITING；
   Gate `workflow.task.complete` → `completeTaskAndContinue` 续跑。
5. **预算**：单次推进最多 50 个节点访问，防止环路打爆。
6. **非目标**：并行网关、子流程、补偿、超时取消、多实例。

## Consequences

- ADR-0060 noop 被本决策取代。
- 无图或非法图在 create/update 时失败；运行失败写入 FAILED + step 证据。
