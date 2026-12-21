# ADR-0084: 插件包装文档与首方编写契约以中文为规范语言

- Status: Accepted
- Date: 2026-12-18
- Decision owners: Framework Core
- Relates to: ADR-0069

## 背景

ADR-0069 要求插件 JAR 内携带 `README.md` / `AI_CONTRACT.md`，并规定
`docs/PLUGIN_AUTHORING.md` 与模板为编写入口。既有英文正文不利于本仓库
中文协作与运维阅读；与 `PLUGIN_ECOSYSTEM_PLAN` 等已中文化材料也不一致。

## 决定

1. **规范语言为简体中文**：以下材料正文使用简体中文撰写与维护：
   - `META-INF/framework/README.md`
   - `META-INF/framework/AI_CONTRACT.md`
   - `docs/PLUGIN_AUTHORING.md`
   - `docs/templates/PLUGIN_*.md`
   - 对应安装 runbook（可镜像包装文档要点）
2. **保留机器标识原文**：`pluginId`、Gate action id、表名/列名、配置键、
   类名、路径、ADR 编号、代码块内容保持英文/既有记号，不翻译。
3. **新增与变更同批更新**：Gate 面或安装步骤变更时，中文包装文档与 ADR
   必须同变更落地（延续 ADR-0069）。
4. **历史 ADR**：已接受的英文 ADR 不强制回译；本日起新增 ADR 默认中文
   （技术标识仍保持原文）。

## 非目标

- 运行时按 Locale 切换文档
- 自动翻译或双语文档强制并存
- 改动 `plugin.json` schema 语言字段

## 后果

- 扫描器仍只校验文档非空存在，不校验语言。
- 人工/AI 编写与评审以中文正文为准；标识符保持可检索。
