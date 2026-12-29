# ADR-0172：Framework MCP 内置服务身份与凭据初始化

- 状态：Accepted
- 日期：2026-12-29
- 关联：ADR-0008、ADR-0012、ADR-0171

## 背景

`framework-mcp` 是 Framework 自带的协议适配服务。此前部署要求管理员先把它当作普通 App
登记，再手工创建 SERVICE Client ID/Secret，并把动态 Client ID 复制到 OAuth introspection
白名单。这把平台内部安全边界暴露成了用户安装步骤，也容易造成环境错配和密钥泄露。

## 决策

1. `framework-mcp` 保持独立部署，不成为业务插件；同时拥有一组稳定的内部
   `SYS/APP -> SYS/APP_INSTANCE -> SYS/SERVICE_IDENTITY` 身份，用于 Core 对调用服务进行审计。
2. 内部 APP 使用 `attributes.kind=PLATFORM_SERVICE`，`core.app.list` 只返回业务 App，
   Studio 不展示该身份。后续由 AI-working 的平台服务管理界面负责运维展示。
3. 初始管理员完成一次性 bootstrap 后，Core 才允许初始化内置 MCP 身份。凭据创建审计记录
   归属该初始管理员，但 MCP 不继承管理员权限，也不自动获得任何 Gate action grant。
4. Core 首次生成一份 owner-only 的凭据文件。Core 读写、MCP 只读；不再通过项目文件、
   浏览器、日志或普通环境变量传递 Client Secret。
5. OAuth introspection 与 HUMAN delegation 按稳定的 Framework MCP APP 身份授权，不再维护
   动态 Client ID 白名单。
6. 初始化是幂等校验，不是自动修复：数据库存在凭据历史但活动凭据或文件缺失时启动失败。
   重启不得恢复已撤销身份。轮换必须通过后续 AI-working 管理操作执行并保留审计。

## 稳定身份

| 对象 | 稳定值 |
| --- | --- |
| App code | `framework.mcp` |
| App kind | `PLATFORM_SERVICE` |
| App Node | `00000000-0000-4000-8000-00000000000f` |
| Instance Node | `00000000-0000-4000-8000-000000000010` |
| SERVICE Identity Node | `00000000-0000-4000-8000-000000000011` |

## 部署边界

- Core：`FRAMEWORK_BUILTIN_MCP_ENABLED=true`
- Core：`FRAMEWORK_BUILTIN_MCP_CREDENTIAL_FILE=/run/framework/secrets/framework-mcp-service.properties`
- MCP：`FRAMEWORK_MCP_SERVICE_CREDENTIAL_FILE=/run/framework/secrets/framework-mcp-service.properties`
- 宿主机密钥目录必须位于 `/data/applications/<application>/secrets`，不得进入 release 或 Git。

生产仍遵循 HTTPS 默认边界；ADR-0171 的私网 HTTP 开关只适用于隔离测试环境。
