---
document_type: module_code_baseline
schema_version: 1
module: framework-mcp
role: adapter
status: active
allowed_internal_dependencies: ["framework-api"]
standards: ../docs/engineering/CODE_STANDARDS.md
---

# framework-mcp 代码基线

## 职责与扩展入口

公开 HTTP/Gate 的 MCP 协议适配；保持 HUMAN 委托与 SERVICE 身份边界。
业务能力通过安装独立插件 JAR 扩展，不加入本模块源码或生产依赖。

## 依赖与边界

只依赖 framework-api；通过公开 Gate/OAuth HTTP 端点工作，不导入内核或插件私有实现。

## 数据与生命周期不变量

无业务数据库或迁移。HUMAN OAuth、委托断言与适配器自己的 SERVICE 身份严格分离。
检查精确资源、Origin/Host 与凭据文件权限，Gate 决定最终动作授权。

## 契约与迁移

HTTP 契约变化同步服务端与 SDK 行为测试；不复制平台角色或 App 授权逻辑，不新增旧协议降级。

## 验证

`mvn -pl framework-mcp -am verify`；跨模块验收显式包含 framework-core 和 framework-acceptance-tests。
`mvn validate` 检查统一 Java 格式、命名与复杂度；`mvn spotless:apply` 修正手写源码排版。
运行规范门禁及 git diff --check；记录未执行的数据库/并发测试，不能把跳过计为通过。
