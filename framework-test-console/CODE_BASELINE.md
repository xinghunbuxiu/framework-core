---
document_type: module_code_baseline
schema_version: 1
module: framework-test-console
role: static-test-client
status: active
---

# framework-test-console 代码基线

静态开发/验收控制台，独立于生产 Core 和 MCP。入口是 HTML、app.js 与样式文件。
只调用公开 REST、OAuth、Gate/MCP，不能直接连数据库或替代服务端授权。
凭据仅在内存；不能写 localStorage、日志或 URL 查询串；测试环境确认与 origin allowlist 必须保留。
不引入业务权限源或私有 handler API。修改协议时同步契约和验收说明。
验证：`node --check framework-test-console/app.js` 与相关浏览器验收，记录未执行部分。
共同规范：`../docs/engineering/CODE_STANDARDS.md`；AI 入口：`../AGENTS.md`。
