# 一等插件编写约定

- Relates to: ADR-0004, ADR-0038, ADR-0069, ADR-0084, ADR-0167
- Audience: 新增或变更 `io.framework.*` 插件的工程师 / AI

这是引入新 Framework 能力插件的**唯一**批准路径。
**不要**「随便加一个 Maven 模块」，也不要为每个新插件去改 Core 散文。
包装文档与本约定正文使用**简体中文**（技术标识保持原文，ADR-0084）。

若你在写 **业务 App**（含第三方 App），请改读 `docs/APP_AUTHORING.md` 与 ADR-0109；
本文件只服务一等插件作者。

## 1. 编码之前

1. 确认真实的 App/产品场景（PLUGIN_ECOSYSTEM_PLAN §11）。
2. 撰写 ADR：所有权、NodeType(s)、Gate actions、数据所有权、non-goals。
3. 决定 Host 薄存储（`fw_plugin_*` + 独占 SPI）还是纯 Gate 门面。
4. 以 `io.framework.*` 下的 reverse-DNS 命名 `pluginId`（一等插件）。
5. **租户/隔离不是插件的事（ADR-0167）**：App 注册后由平台 Gate/Auth 与关系表授权；
   Core `AppScope` + Host 存做行隔离。插件只写本插件业务，禁止 `CallerApps.require` /
   请求体 `ownerAppCode` / 手写跨 App 分支。

## 2. 模块规则

| Allowed | Forbidden |
|---|---|
| 仅依赖 `framework-api` | 依赖 `framework-core` 实现包 |
| 在 `plugin.json` 中声明 `requiredServices` | 将 requiredServices 当作自动 grant |
| 经 Gate / Host SPI 调用其他能力 | 插件→插件 Maven/JAR 业务依赖 |
| 不透明调用方上下文（ids、scopeRefs） | 在表中嵌入另一插件的领域树 |
| 可信一等 shaded JAR + `.sha256` | 任意上传 / 调用方提供的制品路径 |
| 假定 Core 已绑定 `AppScope`（Gate 路径） | 在 handler 里自己拼租户 / 猜别的 App |

## 3. 必需包布局

```text
META-INF/framework/plugin.json       # schemaVersion 2
META-INF/framework/README.md         # 人类：安装、授权、Gate 列表、组合（中文正文）
META-INF/framework/AI_CONTRACT.md    # AI：边界、禁止项、测试（中文正文）
META-INF/services/io.framework.api.plugin.FrameworkPluginProvider
```

Scanner **拒绝**缺失 README / AI_CONTRACT（ADR-0069）。
从 `docs/templates/PLUGIN_README.md` 与 `docs/templates/PLUGIN_AI_CONTRACT.md` 起步。

安装后，文档经 Gate `plugin.docs.list` / `plugin.docs.get` 可读
（SERVICE + Framework 授权）。

### README.md（人工）最低章节

1. Purpose / non-goals  
2. Build & release-root  
3. 预创建 NodeType(s)  
4. requiredServices + 管理员 grant  
5. Gate action 列表（仅 ids；schemas 在 plugin.json）  
6. Composition 说明（**调用方**须传入什么）  
7. 验收测试名（如有，`*HostInstallPostgresTest`）

### AI_CONTRACT.md 最低章节

1. Purpose / Responsibility / Non-ownership  
2. Architecture（api vs Host store vs Gate）  
3. Domain rules + 状态机  
4. Security / composition 规则  
5. Prohibited patterns  
6. Test strategy  

结构参考：`docs/ai/PLUGIN_RUNTIME_ADMINISTRATION.md`。

## 4. 实现清单

1. `framework-plugin-<name>` 模块 + `scripts/build-<name>-plugin.sh`
2. Provider 实现 `FrameworkPluginProvider`；actions 与 `plugin.json` 一致
3. 若有 Host store：Core migration `fw_plugin_*`、`framework-api` 中的 SPI 接口、
   `ExclusiveHostStoreSpiLifecycle` 绑定、仅 ACTIVE 门控的 runners
4. Provider 单元测试；可安装时的 HostInstall Postgres 冒烟
5. ADR + 打包文档与 Gate 面变更在**同一次**变更中更新
6. **不要**把插件追加到中央「清单」章节；发现走 catalog

## 5. App 如何使用插件（勿在 Framework core 文档中复述）

1. 平台将 JAR 放入 `release-root` 并激活  
2. 管理员 grant 已声明服务  
3. App 申请 Gate actions；审批后调用 `POST /gate/invoke`  
4. App 读打包 README 了解组合方式；schemas 来自 catalog/`plugin.json`

## 6. 反模式

- 因「旧服务有这些表」就把单体表拷进插件
- 把业务产品树塞进另一插件的账户/目录行
- 只写 `docs/runbooks` 却发布空文档 JAR
- 每加一个插件就改 Framework overview
