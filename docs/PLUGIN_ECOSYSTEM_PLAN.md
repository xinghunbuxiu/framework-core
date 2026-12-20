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
| **Integration Center**（集成中心） | 对接第三方系统、API 和 SaaS | `CONNECTOR` + `CONNECTION` CRUD/invoke（ADR-0026/0027/0029/0034）+ webhook 受理/可选 HMAC + LOCAL 完成 +→Sync 扇出（ADR-0107/0108/0116/0117）+ Sync 受理 + INBOUND LOCAL / OUTBOUND execute（ADR-0114/0115/0119）+ 资源模板（ADR-0118/0119/0123 method/path/headers/query）；`secretRef`→Secret；字段映射 ADR-0120/0121；accept/delete 目录硬校验 ADR-0122/0124/0126；显式 fail ADR-0125；`http.rest` 基础闭环见 `docs/runbooks/INTEGRATION_THIRD_PARTY_FLOW.md`；不迁入旧单体表 |
| **Event Center**（事件中心） | 业务事件发布、订阅、路由和消费 | 已交付 stub：`CATALOG` + accept-only `event.publish`（ADR-0030）；订阅/投递后续立项 |
| **Scheduler**（任务调度 / 时间分发） | 定时、周期、延迟和一次性任务 | 已交付 stub：`JOB` 只读目录（ADR-0031）；执行引擎后续立项 |
| **Messaging**（消息与通知） | 邮件、短信、站内信、推送及通知规则 | Channel、Template、Message、Notification Rule、Delivery |
| **Workflow**（工作流） | 审批、条件分支、流程编排和人工任务 | Workflow Definition、Instance、Task、Transition |
| **File & Storage**（文件与存储） | 文件上传下载、对象存储、存储策略 | 已交付：`OBJECT` + `PROVIDER`（LOCAL/S3·RustFS，`secretRef`，预签名，ADR-0039/0041） |
| **Search**（搜索） | 全文检索、索引构建和查询 | Index、Document、Query、Rebuild |
| **Reporting**（报表） | 统计、报表、导出和定时报表 | Report Definition、Dataset、Export、Report Run |
| **AI Center**（AI 中心） | 模型接入、推理服务和 AI 能力调用 | Model Provider、Model、Prompt/Task、AI Execution |
| **Payment**（支付） | 支付渠道、退款、支付状态同步 | Payment Provider、Payment、Refund、Webhook |
| **Device**（设备） | 终端/打印机等设备身份与作用域绑定 | DEVICE 目录 + opaque scope USES + resolve + heartbeat + 指令受理 + Core `USES` 物化（ADR-0101…0105；无 OTA/厂商执行） |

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
9. **数据归属清晰**：插件拥有自己的业务数据与业务规则；Framework Core 可为可信一等插件提供薄 Host store（`fw_plugin_*` + SPI），不把 resolve/层级等产品规则做成 Core 产品面。业务 store SPI 仅可授予归属插件；`framework.secret.material` 等内核 SPI 可共享授予。
10. **不把技术细节全部变成 Node**：ClassLoader、Provider、SPI、SDK、构建工具是实现机制，不因其存在就建立业务 Node。
11. **避免过度设计**：没有明确场景、数据所有权和调用契约的能力，不提前创建空壳 Node 或 Plugin。
12. **能力可选**：一个 Framework 部署只安装实际需要的插件；未安装的可选能力不应阻断 Core 启动。业务 Host store SPI（组织/支付/集成/事件/调度）仅在归属插件进程内 ACTIVE 时注册；内核共享 SPI（如 `framework.secret.material`）可在 Core 启动时常驻。事件 outbox / 调度 runner 仅在对应插件 ACTIVE 时轮询，不得在未安装时当作 Core 常驻业务。
13. **插件只提供能力、经 Gate 调用**：插件贡献 Node/Action 并声明 requiredServices；安装后由 Host 注册 SPI，管理员 grant 后插件经 `PluginContext.service` 使用。Core 不因插件存在而把业务规则或 Secret 可用性校验做成 Host 产品面，也不在插件之间建立硬依赖或 Node 交叉旁路。
14. **插件可组合、不硬依赖（系统唤起）**：插件 A 可以使用插件 B 的能力，但不得对 B 的 JAR 做编译依赖，也不得把 B 的领域树嵌进 A 的核心模型。组合方式类似 Android App 互调：声明所需服务 / 经 Gate（或 Host SPI）唤起，由**调用方**传入不透明上下文。产品级回落树、跨域关系扩展放在调用方或自有关系表，而不是塞进被调用插件的账户行（见 ADR-0038；支付仅存支付材料 + opaque `scopeRef` 绑定）。

## 7. 当前支持边界与规划状态

本规划不改变现有 ADR 和已实现契约。当前仓库已有 Plugin API/SPI、Manifest 扫描、依赖校验、制品 SHA-256 完整性校验、Provider 加载、Node 贡献绑定、Gate 集成、生命周期和服务 Grant 等基础实现；具体完成状态以代码、测试和现有模块文档为准。

当前边界仍需明确遵守：

- 当前插件运行模型以可信第一方插件为范围；SHA-256 证明制品完整性，不证明发布者身份。
- Java ClassLoader 隔离不是安全沙箱，不得据此运行不可信第三方代码。
- 多实例动态插件生命周期协调尚不能视为已支持；遵守 ADR-0011 和 ADR-0013 的拓扑限制及验收要求。
- 插件签名、发布者信任、第三方插件隔离、分发中心和选择性部署流水线，必须按实际实现与验收结果标注状态，不能仅因列入规划就标记完成。
- 新插件必须遵守 `docs/PLUGIN_AUTHORING.md`；说明进 JAR（`README.md` / `AI_CONTRACT.md`，ADR-0069；正文简体中文 ADR-0084）。总 Framework 文档只写发现/接入规则，不维护插件清单大全。
- PLUG-02：`release-manifest.json`（ADR-0075）+ 可选签名（ADR-0085）+ 公钥生命周期（ADR-0090）+ 文件系统注册表发布/同步（ADR-0091）；HTTP/OCI 远程协议仍属后续。
- Event Center（ADR-0030/0035/0040/0042/0068/0070/0083）已落地内置 `framework.ping`、持久 outbox、可选 Kafka/Redpanda 投递（默认 noop）、精确类型订阅 CRUD（含 `event.subscription.update`）与进程内投递账本、`consumerRef` 方案（`noop:`/`log:`/`gate:`）；`gate:<actionId>` 经 Host 配置的 Client Credentials 签发 SERVICE token 后进程内 `GateDispatcher` 唤起（未配置或失败则该订阅 FAILED）。
- File & Storage（ADR-0039/0041）已落地 OBJECT + PROVIDER（默认 LOCAL；S3/RustFS 经 `credentialSecretRef`；presign-put/get + confirm）。
- Scheduler（ADR-0031/0036/0043/0076）已落地任务 CRUD（含 `scheduler.job.update`）、进程内 cron runner，以及可选 `fireEventTypeId`→Event outbox（无 JAR 硬依赖；Event 未安装则 fail closed）。
- Integration CONNECTION（ADR-0029/0034）已落地动态 CRUD + `http.rest` live invoke。
- Organization Directory（`io.framework.organization`，ADR-0032/0044/0045/0073/0074）已落地目录 CRUD（含 `CENTRAL_WAREHOUSE`/`CENTRAL_KITCHEN`）、成员/DataScope resolve、可选 `frameworkNodeId` 绑定、可选父边 `CONTAINS`→`fw_node_relation` 物化（clear/disable 同步 revoke）；支付 USES 仍由 payment 插件负责。
- Payment Account（`io.framework.payment`，ADR-0033/0037/0038/0051/0057/0058/0064…0067/0072/0086/0087/0088/0089）已落地支付材料 CRUD、scope USES、下单/退款账本；统一执行模型：`mode=channel` 下 Framework 做微信/支付宝预下单、回调验签与退款执行（App 配账户/Secret、展示调起参数并转发回调）；另保留 `local` 冒烟与 `notify` 逃生舱。
- Messaging（ADR-0046/0052/0059/0078）、Workflow（ADR-0047/0053/0060/0079）、Search（ADR-0048/0054/0061/0080）、Reporting（ADR-0049/0055/0062/0081）、AI（ADR-0050/0056/0063/0082）、Event 订阅（ADR-0083）已落地目录 CRUD（均含 catalog `update`）+ 受理账本 + 进程内 LOCAL 完成/投递，并具备本机 PG HostInstall 冒烟；真实外发/步骤/检索/渲染/推理引擎按业务再立项。
- Device（ADR-0101…0105）已落地设备登记 + USES + resolve + heartbeat + 指令受理账本 + reify 自动物化 Core `USES`（协议见 ADR-0104）；OTA/厂商协议执行仍属后续或边缘侧。
- 跨插件 USES→`fw_node_relation` 物化协议（ADR-0104）：插件表为 SoT；reify / bind-with-source 默认自动镜像；unbind 撤销；安装不写实例边。
- **App 生态（ADR-0109）**：第三方/大量 App 经 Gate 组合能力是目标态；一机构多 App 时组织人员可共用、业务数据与 grants 按 App 隔离。新人路径见 `docs/APP_AUTHORING.md`（能力包 pack.* 为文档索引）。不可信第三方**插件**进程内执行仍不在 v1。
- Integration CONNECTION 另含 inbound webhook 受理/可选 HMAC + LOCAL 完成 + 显式→Sync 扇出（ADR-0107/0108/0116/0117），Sync 受理 + INBOUND LOCAL（含映射，ADR-0121）/ OUTBOUND `sync.execute`（ADR-0114/0115/0119），以及资源 HTTP 模板（method/path/headers/query，ADR-0118/0119/0123）与字段映射（ADR-0120/0121）、accept/catalog/CONNECTION 硬校验（ADR-0122/0124/0126）及显式 fail（ADR-0125）。`http.rest` 基础闭环；流程：`docs/runbooks/INTEGRATION_THIRD_PARTY_FLOW.md`。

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
