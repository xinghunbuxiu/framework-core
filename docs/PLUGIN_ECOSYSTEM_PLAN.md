# Framework Plugin 体系规划

- 状态：规划基线（不是全部已实现的承诺）
- 范围：Framework Core 的内部 Plugin 体系与候选业务插件
- 适用仓库：`xinghunbuxiu/framework-core`

## 1. 目标与基本概念

Framework 采用 Node 组织能力、Plugin 组织交付的方式：

- **Node**：能力和业务规则的组织单元，拥有自己的身份、Action、输入输出契约、权限要求和生命周期。
- **Plugin**：可独立构建、版本化、安装、启停和升级的交付单元。一个 Plugin 可以贡献一个或多个 Node。
- **Gate**：受保护 Action 的统一调用入口。外部可调用的插件 Action 仍须经过 Gate 和 Auth。
- **App**：使用 Framework API/协议的外部应用，不因调用 Framework 能力而成为内部 Plugin。

因此，**Plugin 不等于 Node**。不要为每个插件包强制创建一个同名 Node，也不要把所有业务能力塞进 `SYS/PLUGIN`。

## 2. 插件管理入口：唯一的 `SYS/PLUGIN` Node

Framework 只保留一个插件管理 Node：`SYS/PLUGIN`。插件管理能力通过该 Node 的 Actions 暴露，不为每一种管理操作再建立一套平行管理 Node。

管理能力按使用场景分组：

| 能力组 | 典型使用场景 | 主要职责 |
|---|---|---|
| Registry | 新插件进入 Framework | 登记 Plugin ID、Manifest、版本及来源元数据 |
| Install | 管理员安装插件 | 制品校验、依赖预检、安装记录 |
| Runtime | 管理员启用或停用插件 | 启动、停用、运行状态及清理 |
| Dependency | 安装、升级、卸载时 | 依赖解析、版本兼容、冲突和顺序检查 |
| Permission | 插件申请 Framework 服务 | 权限声明核验、管理员授权、撤销和调用时检查 |
| Update | 插件发布新版本 | 升级、迁移、回滚及版本状态 |
| Distribution | 管理员或开发者获取插件 | 插件目录、版本发现、发布和下载 |
| Configuration | 插件运行和维护 | 插件配置、配置校验、数据迁移策略 |
| Operations | 管理员排查问题 | 健康状态、日志、异常、审计和诊断 |

以上是 `SYS/PLUGIN` 内的能力分组，不是要求建立 9 个额外 Node。实际 Action 应按现有 Gate/Manifest 规范定义。

## 3. 候选业务插件目录

以下是 Framework 可扩展业务能力的候选目录，用于规划和评估，不表示必须一次性全部开发或全部属于 Core。

| 候选 Plugin | 主要使用场景 | 典型贡献能力 / Node |
|---|---|---|
| **Integration Center**（集成中心） | 对接第三方系统、API 和 SaaS | 首片：`APP.io.framework.integration/CONNECTOR`（安装时注册到 Host）；后续可选 Connection/Webhook/Sync 等 Node |
| **Event Center**（事件中心） | 业务事件发布、订阅、路由和消费 | Event Type、Subscription、Route、Delivery、Consumer |
| **Scheduler**（任务调度 / 时间分发） | 定时、周期、延迟和一次性任务 | Schedule、Trigger、Job、Execution、Retry |
| **Messaging**（消息与通知） | 邮件、短信、站内信、推送及通知规则 | Channel、Template、Message、Notification Rule、Delivery |
| **Workflow**（工作流） | 审批、条件分支、流程编排和人工任务 | Workflow Definition、Instance、Task、Transition |
| **File & Storage**（文件与存储） | 文件上传下载、对象存储、存储策略 | File、Object、Bucket、Storage Provider |
| **Search**（搜索） | 全文检索、索引构建和查询 | Index、Document、Query、Rebuild |
| **Reporting**（报表） | 统计、报表、导出和定时报表 | Report Definition、Dataset、Export、Report Run |
| **AI Center**（AI 中心） | 模型接入、推理服务和 AI 能力调用 | Model Provider、Model、Prompt/Task、AI Execution |
| **Payment**（支付） | 支付渠道、退款、支付状态同步 | Payment Provider、Payment、Refund、Webhook |

### 优先级建议

1. **Integration Center**：第一个真实内部 Plugin，用于验证独立插件交付和第三方系统接入场景。
2. **Event Center**：为跨插件事件订阅和解耦提供基础能力。
3. **Scheduler**：解决按时间触发任务的场景，与事件分发协作。
4. 其余插件按真实业务需求逐个立项，不预先建设空壳。

## 4. 三种能力的职责边界

Event Center、Scheduler 和 Integration Center 不应合并成一个“大集成模块”：

- **Scheduler 决定何时触发**：例如每晚执行一次同步任务。
- **Event Center 决定事件如何传递**：发布事件、匹配订阅者、路由和投递。
- **Integration Center 决定如何连接外部系统**：使用连接凭证和 Connector 调用外部 API，处理 Webhook、字段映射和数据同步。

典型协作：

`Scheduler → Event Center → Integration Center → External System`

例如：Scheduler 到达设定时间后发布“同步任务到期”事件；Event Center 将事件投递给订阅者；Integration Center 使用指定 Connector 执行外部系统同步，并将结果作为事件或执行结果返回。

这只是组合示例，不代表三个插件必须互相强依赖。应通过稳定契约和可选依赖组合。

## 5. Node 的设计规则

每个业务 Plugin 根据真实能力贡献一个或多个 Node。Node 应按业务身份、职责和生命周期划分，而不是按 Java 类、数据库表或菜单页面划分。

例如 Integration Center 可以贡献以下 Node：

- `INTEGRATION/CONNECTOR`：连接器定义与能力注册。
- `INTEGRATION/CONNECTION`：某个外部系统的连接实例及其安全配置引用。
- `INTEGRATION/WEBHOOK`：Webhook 接入配置与处理状态。
- `INTEGRATION/SYNC`：数据同步定义和执行状态。

以上是候选结构，最终应根据 NodeType、关系、Action、权限和数据生命周期确定，不要求照单全收。

Node 的 Action 必须定义明确的输入输出 Schema、调用主体要求和授权要求。敏感凭证不得放入普通 Node attributes；应由受控 Secret/credential 能力管理。

## 6. 架构原则

1. **一个管理入口**：插件管理统一归属 `SYS/PLUGIN`，不建立第二套插件管理体系。
2. **Node 与 Plugin 分离**：Node 表达能力和业务身份；Plugin 表达安装、版本和交付边界。
3. **一个 Plugin 可贡献多个 Node**：按业务内聚组织，不按包名机械映射。
4. **Gate 是受保护调用边界**：不得绕过 Gate/Auth 直接暴露插件 Action。
5. **声明不等于授权**：Manifest 中的服务或权限声明不自动产生有效 Grant。
6. **API/SPI 稳定且独立**：插件依赖公开 `framework-api`，不得依赖 `framework-core` 内部实现。
7. **插件独立交付**：插件可独立构建和版本化；不能要求无关插件随之重建。
8. **安全失败关闭**：制品、身份、权限或状态无法验证时拒绝执行。
9. **数据归属清晰**：插件拥有自己的业务数据；Framework Core 不接管插件业务数据。
10. **不把技术细节全部变成 Node**：ClassLoader、Provider、SPI、SDK、构建工具是实现机制，不因其存在就建立业务 Node。
11. **避免过度设计**：没有明确场景、数据所有权和调用契约的能力，不提前创建空壳 Node 或 Plugin。
12. **能力可选**：一个 Framework 部署只安装实际需要的插件；未安装的可选能力不应阻断 Core 启动。

## 7. 当前支持边界与规划状态

本规划不改变现有 ADR 和已实现契约。当前仓库已有 Plugin API/SPI、Manifest 扫描、依赖校验、制品 SHA-256 完整性校验、Provider 加载、Node 贡献绑定、Gate 集成、生命周期和服务 Grant 等基础实现；具体完成状态以代码、测试和现有模块文档为准。

当前边界仍需明确遵守：

- 当前插件运行模型以可信第一方插件为范围；SHA-256 证明制品完整性，不证明发布者身份。
- Java ClassLoader 隔离不是安全沙箱，不得据此运行不可信第三方代码。
- 多实例动态插件生命周期协调尚不能视为已支持；遵守 ADR-0011 和 ADR-0013 的拓扑限制及验收要求。
- 插件签名、发布者信任、第三方插件隔离、分发中心和选择性部署流水线，必须按实际实现与验收结果标注状态，不能仅因列入规划就标记完成。
- Event Center、Scheduler 等业务插件目前属于候选规划，不应误报为已实现的 Framework Core 原生能力。

## 8. 研发与验收约定

对每个候选 Plugin，先确认是否有真实使用场景，再完成：

1. 业务边界和 Node 清单；
2. NodeType、关系、Action 与输入输出 Schema；
3. 身份认证、授权和 Secret 访问要求；
4. 数据所有权、状态和失败恢复规则；
5. 与其他 Plugin 的依赖及事件契约；
6. 独立构建、安装、启停和卸载验证；
7. 文档、测试与实现状态对齐。

**第一个落地目标是 Integration Center。** 先用它验证一个真实 Plugin 可以独立交付，并向 Framework 贡献多个有明确边界的 Node；之后再决定 Event Center 和 Scheduler 的实现细节及组合方式。
