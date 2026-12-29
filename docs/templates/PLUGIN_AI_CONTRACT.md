# AI 合约 — <Display Name>

变更 `<pluginId>` 时 AI/工程师的强制交接文档（正文简体中文，ADR-0084）。

## 目的 / 职责 / 非所有权

## 架构

- framework-api：平台通用 SPI；核心不包含本插件接口或业务实现。
- 本插件 JAR：API、DTO、provider、私有实现、配置、持久化、后台任务与迁移。
- 新插件不要求配套 host/contract 库；先读本模块 CODE_BASELINE.md。

## 领域与安全规则

## 禁止模式

- import 核心或其他插件实现；可选跨插件依赖只打包公开 API。
- 未附带 README.md / AI_CONTRACT.md 即发布
- 无 ADR + 测试即变更 Gate 面

## 测试策略

## 相关

ADR-0069/0084；`docs/PLUGIN_AUTHORING.md`
