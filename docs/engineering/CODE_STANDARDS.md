---
document_type: ai_code_standard
schema_version: 1
status: active
scope: repository
machine_rules: docs/engineering/module-boundaries.json
validation: node scripts/check-code-standards.mjs
---

# Framework 代码规范：AI 与人工共同执行

本规范约束新增与修改代码。MUST 表示必须满足；验收以代码、行为测试及构建结果为准。
根 `AGENTS.md` 是 AI 入口；模块 `CODE_BASELINE.md` 定义职责和扩展位置；JSON 规则文件与检查脚本
负责检查可机械验证的依赖和源码边界。规范不是“所有字符串都禁止”，而是禁止散落的业务协议判断、
无类型字段读取和未经声明的依赖。错误信息、日志文案、Schema 字段声明可以使用字面量。

## 架构与依赖

| ID | 要求 | 级别 |
| --- | --- | --- |
| ARCH-001 | framework-api 仅平台通用 API；插件公开 API 和 DTO 与实现一起放在所属插件 JAR。 | MUST |
| ARCH-002 | framework-kernel/core 不依赖业务插件、不持有业务表模型、不维护业务插件 ID 分支。 | MUST |
| ARCH-003 | core 只启动装配；插件 API、实现、配置、执行器和迁移由一个插件 JAR 交付。 | MUST |
| ARCH-004 | 插件禁止 import io.framework.core；私有实现可使用 Spring/jOOQ，通过平台公开端口协作。 | MUST |
| ARCH-005 | PluginServiceExport 与 PluginLifecycle 在插件容器内声明；PluginWorker 管理后台任务排空。 | MUST |
| ARCH-006 | 跨插件仅消费公开接口，不 import 实现、不跨表访问；可选依赖只打包公开 API。 | MUST |
| ARCH-007 | 新插件不要求配套 host/contract 库，不改核心 POM、源码、扫描或表清单；经制品安装加载。 | MUST |
| ARCH-009 | 必需启动插件用 AutoConfiguration 与 StartupPluginDefinition 声明；初始化在核心迁移后执行，不注册普通热安装 provider；核心不硬编码其 ID 或实现。 | MUST |
| ARCH-008 | 新库核心只建平台表；插件迁移随安装执行，各自独立历史；旧库迁移保持 checksum 并显式接管。 | MUST |

认证插件负责 HUMAN/SERVICE 凭据、会话、Token、OAuth 和验证码；登录方式 SPI 与公开 DTO 同属认证 JAR。
核心负责统一身份验证入口、Gate 授权、App 关系和审计。认证是必需启动插件，未提供实现即拒绝启动，不能普通热卸载。
Integration 的连接、同步、Webhook 属于 Integration 插件。公开 Java 包名保留兼容，源码不能回迁 base API。认证只通过已发布的 fw_identity_state 投影读取并锁定 Node 状态，禁止写投影或导入核心表模型。
跨类加载器 DTO 按精确版本适配，不要求平台持有每个插件的接口库。跨插件编译依赖须 optional、排除全部传递依赖，并且只打包精确的公开 API 子目录。公司插件是可信同进程代码，子容器不是恶意代码沙箱。

## 协议字段、字符串与类型

| ID | 要求 | 级别 |
| --- | --- | --- |
| TYPE-001 | 固定状态、操作、provider 类型用 enum 或所属契约的常量；使用已定义类型，不重复定义同义码。 | MUST |
| TYPE-002 | jOOQ 使用 `row.get(table.FIELD)`、命名的 `Field<T>` 或类型化 record；禁止按字符串列名读取结果。 | MUST |
| TYPE-003 | JSON 业务入出参优先 DTO/record；动态 JSON 树仅用于 Schema、用户定义映射等真正动态的数据。 | MUST |
| TYPE-004 | 重复的上下文键/属性键引用所属契约常量，例如 `CallerApps.ATTR_APP_CODE`、`AppAttributes.APP_CODE`。 | MUST |
| TYPE-006 | 手写生产代码使用显式 import，不用通配符；Java 包与源码物理目录一致。 | MUST |
| TYPE-005 | Schema 中的 `"namespace"`、SQL 迁移中列名和生成的 jOOQ 声明是协议定义，不机械替换为常量拼接。 | MUST |

正确示例：`row.get(nodeType.NAMESPACE)`、`status == InstallationStatus.ACTIVE`、
`PluginServiceExport<>(owner, Access.SERVICE_ID, Access.CONTRACT_VERSION, Access.class, implementation)`。
错误示例：`row.get("namespace", String.class)`、`"ACTIVE".equals(status)`、
`if (pluginId.equals("company.payment"))` 出现在通用内核生命周期中。

## 数据隔离、安全与事务

| ID | 要求 | 级别 |
| --- | --- | --- |
| SEC-001 | Gate 建立并可靠恢复 AppScope；请求里的 owner/tenant/appCode 只能用于一致性检查，不能充当身份。 | MUST |
| SEC-002 | App 私有数据的 SQL 条件和跨表关联均包含 owner；先过滤再分页；相同业务 ID 可在不同 App 中存在。 | MUST |
| SEC-003 | 后台任务显式携带 owner，写回用同一 owner + ID + revision/status 条件；不得全局按 ID 猜测 App。 | MUST |
| SEC-004 | Secret 通过 `resolvePlaintextForOwner` 原子解析，不能拆成“校验再无 owner 读取”；明文不能返回 Gate。 | MUST |
| SEC-005 | 插件服务需同时满足 Manifest 声明、精确版本、持久授权、服务归属和运行时注册；不得隐式授予权限。 | MUST |
| SEC-006 | ACTIVE App 的 appCode 是稳定租户键；普通属性接口不能改码或清空。 | MUST |
| TX-001 | 状态机、行锁顺序、revision 条件和失败补偿必须明确；外部网络调用不能藏进长期持锁事务。 | MUST |
| TX-002 | 激活失败回滚已注册服务与已进入的 hook；清理失败必须能重试，不能遗留可访问的半激活服务。 | MUST |
| TX-003 | 插件停用须排空 Gate、后台任务和已接纳的导出服务调用；已经取得的服务引用也不能在撤销后发起新调用。 | MUST |
| IO-001 | 插件制品、元数据和解压条目均有实际读取上限；拒绝符号链接；读完后校验上限不等于有界读取。 | MUST |

缺失、禁用、错主等对象不可用情况按业务契约统一返回，避免存在性探测。平台级共享数据必须在模块基线
明确列出，不能因补 owner 麻烦而自行称作共享。日志不输出密码、token、密钥正文或完整认证请求。

## 可维护性和注释

JAVA-001（MUST）：手写 Java 生产代码及测试使用父 POM 固定的 AOSP 四空格格式。
执行 `mvn spotless:apply` 统一排版与清理无用 import，`mvn validate` 校验格式。
生成的 jOOQ 源码只由生成器维护，不纳入手写格式和命名检查。

JAVA-002（MUST）：类型用 UpperCamelCase，方法、成员和参数用 lowerCamelCase，
常量用 UPPER_SNAKE_CASE；禁止通配符 import、冗余 import、一行多个语句和空语句。
Checkstyle 在 validate 阶段执行，公共接口必须有类型级 Javadoc。接口注释还需人工审核错误语义、
归属和线程/事务边界，不能用自动生成的复述性注释充数。

JAVA-003（MUST）：方法圈复杂度不超过 20，方法 NCSS 不超过 80，类 NCSS 不超过 350，
文件 NCSS 不超过 1000。NCSS 统计非注释源码语句，不能通过删注释或压缩排版减少职责。
SQL、Schema 的物理行数不是拆分类的唯一依据；应按账户、订单、渠道、会话、授权等实际变化原因拆分。
禁止针对具体业务类添加豁免或提高阈值绕过失败。

DOC-001（MUST）：每个模块根目录提供 README.md，说明实际职责、依赖边界、源码入口、
构建验证与使用方式，并链接本模块 CODE_BASELINE.md 和本规范。插件打包 README 面向安装使用，
不能替代模块根说明。README、基线、插件元数据与实际代码变更同步维护，禁止复制无关模块职责。
现行 Schema 只保留一个运行时资源入口，删除退役 Schema，不新增旧版本兼容入口或降级解析。
数据中的 schemaVersion 标识实际格式，不因文件重命名而重置；历史数据库迁移保持不变。

单类/方法按职责拆分，不能仅通过移文件、添加工具类或减少行数宣称解耦。新类应有单一变化原因；
不新增复制的状态解析、JSON 映射和配置常量。集合返回值防御性复制；公共 SPI 说明错误语义、归属和
线程/事务边界。复杂校验与补偿逻辑解释“为什么必须如此”，不逐句复述代码。

跨模块契约变更必须同步更新受影响的基线、调用方和正反例测试。对外契约兼容规则、错误码变化和
数据迁移需写入模块基线；不能以 `catch (Exception) { return success; }` 消除真实失败。

## 修改与验收工作流

1. 阅读根规范、机器规则和目标模块基线，确认修改属于该模块。
2. 定位所有生产调用与对应测试；保护现有未提交工作。
3. 在正确所有者模块实现变更；新增模块必须加入根 POM、机器规则和自己的基线。
4. 为权限/归属/状态迁移增加正例、拒绝例和必要的并发/补偿测试。普通格式修改不写镜像实现的测试。
5. 执行 `node scripts/check-code-standards.mjs`、相关行为测试、`mvn -pl <module> -am verify` 和差异校验。
6. 数据库测试使用独立测试库或 Testcontainers；缺少环境时说明未执行的用例，不能写成“全部通过”。
7. 交付说明应包含实际行为、验证证据、兼容影响。发布/推送遵循用户当前授权；不把别人的在途修改混入。

服务授权既在获取引用时校验，也在每次实际调用的接纳入口校验；撤销不能只阻止重新获取引用。
已接纳调用允许完成，撤销提交后接纳的新调用必须拒绝；不能全局注销共享服务影响其他消费者。
支付渠道调用不持有数据库事务；账户/订单/退款读取与结果写回由独立短事务完成，
写回必须保留 owner、状态和 revision 条件。远端失败留下可重试账本，不把未知结果写成支付成功。

禁止通过提高扫描阈值、广泛排除文件、删除失败测试或只改文档来通过验收。机器检查不能证明 SQL 隔离、
授权及竞态正确；这些仍由行为测试和审查验证。CI 的 Maven `verify` 包含该规范检查和 SpotBugs。
