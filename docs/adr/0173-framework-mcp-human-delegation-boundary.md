# ADR-0173：Framework MCP HUMAN 委托与业务 App 边界

- 状态：Accepted
- 日期：2026-12-29
- 关联：ADR-0020、ADR-0172

## 背景

内置 `framework-mcp` 使用稳定的 `framework.mcp` SERVICE 身份完成 OAuth introspection、
HUMAN 委托和 Gate 传输认证。该身份不是业务 App，不能代表任意业务 App 调用 SERVICE
动作，也不能获得跨 App 的共享权限。

旧实现只允许委托断言调用同时要求 SERVICE 和 HUMAN 的动作，并从 MCP 工具目录排除了
HUMAN-only 动作。因此 `core.app.register`、`core.app.list` 等平台管理动作无法通过
Framework MCP 使用；相反，SERVICE-only 业务动作却会出现在共享 MCP 目录中。

## 决策

1. 内置 Framework MCP 只公布 HUMAN-only Gate 动作，即 `requiresHuman=true` 且
   `requiresService=false`。
2. Agent Host 的 OAuth 用户身份通过一次性 `delegated_human` 断言进入 Gate。Gate 按原
   HUMAN 角色和精确 action grant 授权，MCP 不继承管理员权限。
3. `framework.mcp` SERVICE 凭据在 HUMAN-only 调用中只验证委托通道，并验证断言确实绑定
   当前 MCP 服务。它不是动作 SERVICE principal，不参与 App Manifest 或 App action grant
   计算。
4. SERVICE-only 和 SERVICE+HUMAN 动作不由共享内置 MCP 暴露。它们必须在后续明确的
   目标 App 服务上下文中使用该 App 的 SERVICE 身份、Manifest 和 action grant；禁止回退
   到 `framework.mcp` 身份。
5. 直接 Gate 调用保持不变：HUMAN-only 动作仍可使用 `X-Human-Authorization`；普通 HUMAN
   token 与委托断言不得同时提交。

## 安全结果

- OAuth 登录只证明当前 HUMAN，会继续受角色、精确 action grant、会话和凭据状态约束。
- 共享 MCP 无法借内置 SERVICE 身份跨 App 调用业务动作。
- 委托断言继续绑定 OAuth grant、HUMAN session、MCP SERVICE、resource、Gate audience，
  并且只能消费一次。

本 ADR 仅废止 ADR-0020 中“委托必须用于 SERVICE+HUMAN 动作”和“HUMAN-only 动作必须拒绝”
两条限制；ADR-0020 的断言绑定、一次性消费和失败关闭要求继续有效。
