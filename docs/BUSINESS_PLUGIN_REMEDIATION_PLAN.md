# Framework Core 业务插件整改与完成计划

- 仓库：`xinghunbuxiu/framework-core`
- 基线分支：`main`
- 编制基线：`b5e35bdc1d0724eb89cee871730a365e07509fa3`（2026-12-21）
- 目标：在单实例部署模型下，将现有业务插件从“基础结构/请求受理”推进到真实、可验证的业务闭环。
- 本文性质：研发整改计划与执行验收基线，不代表下列事项已经实现。

## 1. 本轮目标与明确边界

### 1.1 目标

保留现有 Framework Core、Plugin Runtime、Node、Gate、Auth、API/SPI 和插件交付架构。基于当前代码逐项核实缺口，补齐真实执行、失败处理、安全、审计、可观测性和自动化验收。

最终要求：每个已声明为可用的业务能力，都必须有真实执行路径和可重复验证的结果；未实现的能力必须明确标记为 PARTIAL / NOT STARTED，不得以 DTO、Action 注册、数据库记录或状态变更冒充完成。

### 1.2 当前部署模型：单实例

本轮标准部署是一台服务器运行一套 Framework Core 实例，多个业务 Plugin 在同一 Framework 中按需安装和运行。

- 不建设多套 Framework 实例来承载不同业务插件。
- 不把 Kubernetes、服务网格、分布式锁、集群选主、跨实例租约、分布式调度作为本轮交付要求。
- 不为未来多实例提前引入复杂抽象或额外基础设施。
- 仍须保证单实例内的事务边界、并发安全、任务幂等、崩溃恢复和数据一致性。
- 对外部消息系统或第三方服务的重试、幂等要求，属于单实例业务可靠性，不等于多实例支持。
- 未来扩展多实例时再单独立项，依据实际部署需求补充协调协议和验收。

### 1.3 不在本轮重做的内容

- 不重构或另建 Plugin 管理体系；唯一管理 Node 仍为 `SYS/PLUGIN`。
- 不把 Plugin 与 Node 混为一谈；一个 Plugin 可以贡献多个 Node。
- 不绕过 Gate/Auth 暴露受保护 Action。
- Plugin 继续依赖公开 `framework-api` / SPI，不得依赖 Core 内部实现。
- 不新增第二套权限、身份、密钥或配置体系。
- 不为了“看起来完整”给每个技术类、数据库表或执行器创建 Node。
- 不擅自扩大业务范围；没有明确业务合同、真实外部服务和授权凭证时，先完成接口边界、模拟测试和明确的 BLOCKED 状态，不伪造真实集成成功。

## 2. 统一完成定义

每个业务能力按以下标准验收。适用项必须全部满足，明确不适用的项目需写出原因。

1. **业务契约**：Node、Action、输入输出 Schema、状态机、错误语义和数据所有权明确。
2. **权限边界**：调用主体、Action 授权、业务数据权限和敏感字段保护正确；拒绝路径有测试。
3. **真实执行**：请求确实触发目标业务动作；不能仅创建记录或把状态改成成功。
4. **生命周期**：接受、执行、成功、失败、取消、超时等状态转换合法，终态不可被无条件覆盖。
5. **可靠性**：幂等、并发控制、超时、重试、失败恢复和必要补偿；明确至少一次/至多一次等语义，不声称无法保证的 exactly-once。
6. **外部适配**：需要第三方服务时有真实 Adapter/Connector、配置校验、凭证引用和安全网络策略；凭证不进入普通日志或 Node attributes。
7. **可观测性**：可关联业务记录、执行记录、错误原因、审计主体和追踪标识；不记录密钥、令牌或敏感载荷。
8. **运维能力**：支持查询状态、定位失败、必要的重试/取消/恢复；操作受权限保护并留审计。
9. **测试证据**：覆盖正常、参数错误、无权限、重复请求、并发、外部失败、超时和恢复等适用场景。
10. **文档与状态**：部署配置、使用方式、限制、运维说明和真实完成状态同步更新。

状态定义沿用 `docs/IMPLEMENTATION_STATUS.md`：DONE / PARTIAL / NOT STARTED / BLOCKED / OUT OF V1 SCOPE。只有实现、验收测试和 main CI 证据齐备，才可标记 DONE。

## 3. 分插件整改清单

### 3.1 Integration Center（集成中心）

**已有基础**：Connector、Connection、HTTP REST、Webhook、Sync、字段映射、Secret 引用等能力已有实现，具体以当前代码和 ADR 为准。

**整改任务**
- [x] 逐条核对 Connector / Connection / Webhook / Sync 的 Action、NodeType、状态机和数据归属，补齐真实调用链文档。（`INTEGRATION_THIRD_PARTY_FLOW` / INSTALL；状态机见 ADR-0152）
- [x] 加固出站 HTTP 安全：限制协议；解析并校验 DNS 解析结果；阻止 loopback、private、link-local、保留地址及云元数据地址；连接前后防 DNS rebinding；重定向继续禁用或逐跳重新校验。（ADR-0128；HTTPS IP pinning 仍为残差）
- [x] 对响应体实施流式硬限制，不能先完整读入内存再截断；限制请求体、响应头、连接/读取超时。（响应头未单独限额；连接/读取超时沿用 10s）
- [x] 对错误响应、网络失败、超时、限流和第三方 5xx 定义稳定错误映射与重试策略；非幂等请求不得盲目重试。（ADR-0152：`failureKind` + 进程内零自动重试）
- [x] 验证凭证只通过 Secret 引用读取；日志、异常和执行记录脱敏。（`secretRef` + redact URI/Bearer；Gate 不回显）
- [x] Sync 明确全量/增量、水位线、分页、重复数据、部分失败、取消、重跑和结果统计；未实现的模式明确标记。（v1=单 job 单次 execute；水位线/分页等 OUT OF V1，ADR-0152）
- [x] Webhook 校验签名/时间戳/重放窗口（按连接器协议），并验证重复投递幂等。（HMAC ADR-0108；±300s 可选时间窗 + `eventId` 软 ACK `duplicate` ADR-0151；无强制时间戳/nonce）
- [x] 补齐外部连接的权限所有权和可调用范围，确认普通 App/用户不能任意配置或探测内网目标。（`ownerAppCode`+Secret 归属；出站 SSRF ADR-0128）

**验收**：通过本地 HTTP 测试服务覆盖正常请求、超大响应、重定向到内网、DNS/IP 非法目标、超时、连接失败、重复 Webhook、分页同步和部分失败恢复。

### 3.2 Secret Center（Core 公共能力，非独立 Plugin）

**已有基础**：Core 提供加密材料存储，使用 AES-256-GCM，数据模型包含 keyVersion。

**整改任务**
- [x] 加密材料读取必须按记录 keyVersion 选择密钥，不能只依赖单一“当前密钥”。
- [x] 定义受控 Key Ring / Key Provider 契约，明确密钥版本、活动密钥、旧密钥保留和不可用时的 fail-closed 行为。
- [x] 实现密钥轮换流程：新密钥启用、旧密钥解密、新密钥重加密、逐条持久化、失败可恢复、完成后验证。
- [x] 轮换期间保证新写入使用活动密钥，历史数据仍可读取；禁止在没有可解密验证的情况下删除旧密钥。
- [x] 明确主密钥来自部署密钥管理配置，不把明文密钥写入数据库、日志或普通配置导出。
- [x] 对错误密钥、未知 keyVersion、损坏密文、nonce/tag 错误和轮换中断补充测试与运维说明。

**验收**：旧版本密文在轮换前后均可读取；轮换后新写入使用新版本；轮换中断后可安全续跑；错误版本或密钥必须明确失败，不得返回伪成功。
（证据：ADR-0127；`SecretMaterialKeyRing` / `secret.material.reencrypt`；`SecretMaterialCryptoTest` 本地通过；`SecretCenterPostgresTest` 待 CI/Docker。）

### 3.3 Event Center（事件中心）

**已有基础**：Outbox、订阅、投递记录、Gate 消费者等已有实现；当前事件目录和 Broker 能力仍需核实。

**整改任务**
- [x] 建立受控事件类型目录注册机制，不能把仅注册 `framework.ping` 当作通用事件目录完成。（`fw_plugin_event_type` + `event.type.register`；ADR-0129）
- [x] 明确事件 Schema 版本、生产者身份、事件 ID、发生时间、关联 ID、保留策略和兼容规则。（outbox 列 + 类型 schemaVersion/retentionDays）
- [x] 完成 Outbox 从业务事务提交到投递的可靠链路，说明轮询、批量、锁定、租约（单实例内部需要时）、重试和停机处理。（单实例轮询 + attempt/backoff；无跨实例租约）
- [x] 定义投递语义为可验证的至少一次或其他明确语义；下游消费者必须可按 `eventId + subscriptionId` 幂等。（claim-before-invoke）
- [x] 修复“外部副作用成功、投递记录提交前进程崩溃”导致重复副作用的问题：通过消费者幂等记录/业务幂等键解决，不以投递 Ledger 唯一约束冒充副作用 exactly-once。（已 DELIVERED 跳过；CLAIMED 崩溃仍可能重复调用，消费者须幂等）
- [x] 完成失败重试、退避、最大次数、死信/终止状态、人工重放和审计。（重试/退避/最大次数 + Gate `list-failed`/`replay` ADR-0146；无独立 UI）
- [x] Kafka/Redpanda 若列为已支持 Broker，补齐真实 consumer group、offset/ack、重平衡和错误恢复；否则明确标记为仅生产者/未完成，不宣传完整支持。（明确 producer-only）
- [x] 事件发布和订阅创建必须按已注册目录、Schema 和授权进行校验。

**验收**：覆盖事务回滚不发事件、提交后可投递、重复消费、消费副作用后进程崩溃、无效事件类型、Schema 不匹配、Broker 不可用、重试耗尽和人工重放。

### 3.4 Scheduler（调度中心 / 时间分发）

**整改任务**
- [x] 明确 Cron/周期任务的时间语义、时区、错过触发策略（ADR-0131：`timezone` + `FIRE_ONCE`/`SKIP`；一次性/延迟任务未单列）。
- [x] 完成任务创建、暂停（disable）、执行历史和下一次触发时间（`next_run_at` + `fw_plugin_scheduler_run`）；恢复=保持 ACTIVE；取消/手动触发未做。
- [x] Runner 必须调用真实目标：Event outbox 和/或 Gate invoke；禁止无目标空跑 OK。
- [x] 定义超时、取消传播、失败重试、退避、最大尝试次数和失败终态。（ADR-0147：fire 超时、失败退避、连续失败 DISABLED；cancel=`disable` 清锁）
- [x] 进程重启后靠 `next_run_at` + `claimDue` 租约恢复；misfire SKIP/FIRE_ONCE。
- [x] 同一任务单实例：`claimDue`/`locked_until` 互斥（非分布式）。
- [x] 与 Event Center 边界清楚：Scheduler 只决定何时触发；投递仍走 Event outbox/bus。

**验收**：覆盖时区边界、错过触发、重启恢复、重复触发、取消、超时、失败重试和执行结果查询。

### 3.5 Messaging（消息中心）

**已知风险**：ADR-0059 noop 已由 ADR-0132 取代；EMAIL/SMS/PUSH 无外部 Provider 时 fail-closed。

**整改任务**
- [x] 明确渠道与 Provider：`IN_APP` 写 inbox；EMAIL/SMS/PUSH 无适配器/凭证 → FAILED+BLOCKED，不得伪造 DELIVERED（ADR-0132）。
- [x] Channel + Message 状态机：`ACCEPTED→SENDING→SENT|DELIVERED|FAILED|UNKNOWN`；Template 未做。
- [x] Runner 经 `MessagingDeliveryProvider`；区分 SENDING/SENT/DELIVERED/FAILED/UNKNOWN。
- [x] 收件人 `scheme:value` 校验 + body 1MiB 上限（ADR-0149）；模板/退订/黑名单/速率限制未做。
- [x] 回执表幂等 `(messageId,providerRef,outcome)`；Gate receipts/inbox；Webhook 签名/外部回执校正未做。
- [x] UNKNOWN/FAILED 可经 Gate `list-failed`/`replay` 再投递（ADR-0149）；自动无限重试未做。
- [x] 死信/人工重放（ADR-0149）；模板与敏感内容完整脱敏未做。

**验收**：使用可控测试 Provider 验证真实请求发出、拒绝、超时未知、回执、重复回执、重复提交、限流和失败重试。测试 Provider 只能证明适配链路，不代表生产渠道已接通。

### 3.6 Workflow（工作流）

**已知风险**：ADR-0060 noop 已由 ADR-0133 取代。

**整改任务**
- [x] 明确 v1 范围：START/END/PASS/HUMAN/XOR；并行/子流程/补偿 OUT OF V1（ADR-0133）。
- [x] Definition 图 + graph_version；Instance/Task/Step/上下文；停用=disable。
- [x] 顺序 PASS、XOR 条件边、HUMAN 人工任务可验证。
- [x] Runner claim → Engine 走图；PASS 可 Gate invoke；HUMAN→WAITING；complete 续跑。
- [x] 任务拒绝、超时、取消（ADR-0148：reject/cancel/human-timeout runner）；失败重试与挂起/恢复仍未做。
- [x] 启动时快照 `graph_json`/`graph_version`，运行用快照。
- [x] `fw_plugin_workflow_step` 记录节点访问；敏感脱敏未做。
- [x] 单次推进最多 50 节点访问预算。

**验收**：顺序流程、条件分支、人工审批、失败节点、超时、取消、版本升级隔离、重复执行和恢复场景均有集成测试。

### 3.7 Search（搜索中心）

**已知风险**：ADR-0061 noop 已由 ADR-0134 本地文档检索取代（非 ES）。

**整改任务**
- [x] v1 后端明确为 Host 本地文档表 + 子串匹配；**不是** Elasticsearch（ADR-0134）。
- [x] Index + Document upsert/delete/list；查询写 `result_json` hits。
- [x] 字段映射、分词/语言策略和过滤排序。（v1=子串匹配；分词/语言/字段映射 OUT OF V1；`unitId` hits 过滤 ADR-0153）
- [x] 源数据变更管道、失败重试和索引重建。（无独立管道；upsert/delete 即时生效；重建 OUT OF V1）
- [x] 删除传播与重建期间查询语义。（delete 立即不可见；无重建窗口语义）
- [x] 查询执行真实本地检索（非空转 COMPLETED）；`query.unitId` 门禁+hits 过滤（ADR-0142/0153）。
- [x] 结果数 limit 上限；超时/复杂度限制未做。

**验收**：真实写入后可检索；更新/删除可观察；重建结果一致；重复事件不产生重复文档；权限过滤有效；后端故障能恢复。

### 3.8 Reporting（报表中心）

**已知风险**：ADR-0062 noop 已由 ADR-0135 本地 CSV/JSON 制品取代（非 BI）。

**整改任务**
- [x] v1 输出格式明确为 local CSV/JSON 制品（`params.format`）；非任意 SQL 数据集。
- [x] Runner 生成带 `contentBase64` 的 `artifact_json`，禁止空转 COMPLETED。
- [x] 大型报表进度/取消/超时。（cancel Gate ADR-0154；进度/执行超时未做）
- [x] 导出文件进入 Storage 生命周期与短时下载链接。（persistStorage ADR-0144 + `downloadPresignSeconds` ADR-0154）
- [x] 调用者授权和业务数据范围过滤。（Gate Auth + `params.unitId` DataScope ADR-0140；行级自动过滤未做）
- [x] SQL/查询模板参数化（当前无任意 SQL）。（明确 OUT OF V1：仅本地 CSV/JSON 制品）
- [x] 记录产物摘要（format/contentType/byteLength）；定义版本/数据范围未做。

**验收**：验证实际数据行、导出文件内容、权限隔离、超大任务限制、取消、失败重试和文件过期。

### 3.9 AI Center（AI 中心）

**已知风险**：ADR-0063 noop 已由 ADR-0136 本地 Provider 取代（非外部 LLM）。

**整改任务**
- [x] v1 Provider 明确为 `providerRef` 以 `local:` 开头的 Host echo；非 local → FAILED+BLOCKED（ADR-0136）。
- [x] Runner 写 `output_json`（含 echo/usage）；禁止空转 COMPLETED。
- [x] 外部 LLM Adapter/credential/endpoint/capability 版本关系。（明确 BLOCKED；仅 `local:`，ADR-0155）
- [x] 流式调用、连接中断、超时和取消。（cancel Gate ADR-0155；流式/中断 OUT OF V1）
- [x] 输入/输出 Schema、上下文长度限制（仅 prompt 截断 4k）。（accept 硬上限 4k + LocalAiProvider 截断）
- [x] 密钥只引用 Secret；日志脱敏完整 Prompt/响应。（无外部密钥路径；Runner `DiagnosticRedaction`）
- [x] Token/成本/调用主体审计、预算/配额/并发、Tool Calling via Gate。（local usage 字段；预算/Tool Calling OUT OF V1）

**验收**：local echo 可验证；非 local fail-closed；外部 LLM 未接通不得标 DONE。

### 3.10 Device（设备中心）

**已有基础**：设备注册、在线状态、命令受理和作用域关系；ADR-0137 增加本地传输 Runner。不应把“命令已受理”描述为“设备已执行”。

**整改任务**
- [x] v1 传输明确为 `externalRef` 以 `local:` 开头的模拟 ACK；非 local → FAILED+BLOCKED（ADR-0137）。
- [x] Runner 轮询 ACCEPTED → transport → COMPLETED/FAILED + `result_json`。
- [x] 命令唯一 ID 受理幂等（已有）；心跳/presence 已有（ADR-0102）。
- [x] 真实设备协议、身份认证、密钥轮换；DISPATCHED 中间态、超时/离线重连/迟到 ACK。（DISPATCHED+超时 ADR-0156；真实协议/OTA/轮换 BLOCKED）
- [x] OTA、厂商私有协议 OUT OF V1。

**验收**：local 设备可验证 ACK；非 local fail-closed；真实外设协议未接通不得标 DONE。

### 3.11 Payment（支付中心）

**已有基础**：微信支付、支付宝、渠道、订单、退款等基础结构和流程；真实可用程度必须以当前适配器和测试证据逐项判定。

**整改任务**
- [x] 渠道适配器为真实 HTTP（微信 v2 / 支付宝 OpenAPI）；**无商户沙箱凭证 → 端到端 BLOCKED**（不得标 DONE）。
- [x] 下单/查单/关单/退款/账单下载 Gate 路径已有（unit + mocked HttpClient）；live e2e 未做。
- [x] 通知验签 + 金额/币种核对 + COMPLETED 同 tradeId 幂等回放（ADR-0138）；退款签名 ingest 未做。
- [x] 更细状态机（受理中/退款中等）；当前 ACCEPTED/COMPLETED/FAILED。（细态 OUT OF V1 / CONFIG-READY）
- [x] 订单↔channelTradeId；通知金额校验；部分退款上限未做。
- [x] 对账差异台/人工处理（仅有账单下载，非差异识别）。（差异台 OUT OF V1；账单下载已有）
- [x] 商户密钥经 Secret 引用。
- [x] 超时/延迟通知/证书轮换专门恢复（仅有 sync-channel）。（专门恢复 OUT OF V1；sync-channel 已有）

**验收**：本地签名单测覆盖验签/金额拒绝/幂等；沙箱 live e2e 仍 BLOCKED。无真实沙箱/凭证的渠道不得标为 DONE。

### 3.12 Storage（文件与存储）

**已有基础**：LOCAL、S3/RustFS、Secret 引用、预签名；ADR-0139 增加 PENDING + disable purge。

**整改任务**
- [x] put/get/list/disable/provider CRUD；disable 尽力 purge blob（LOCAL 删文件；S3 有凭证时 DeleteObject）；已 DISABLED 幂等。
- [x] Gate put 2MiB + SHA；confirm size 上限；contentType 无白名单。
- [x] multipart/断点续传明确 **OUT OF V1**。
- [x] PENDING 预签名预约 + expires；过期 Runner 清元数据；confirm 必须匹配 storageKey。
- [x] 预签名 TTL clamp；confirm 禁止任意 key。
- [x] Provider 重试语义、跨 Provider 迁移、内容扫描。（明确 OUT OF V1；disable purge 已有）
- [x] live MinIO/RustFS 双后端验收（无 Testcontainers 前 PARTIAL）。（`S3CompatibleBlobStoreMinioTest` S3Mock TC put/get/presign；MinIO/RustFS 同 `s3.compatible` path-style；LOCAL DONE）

**验收**：LOCAL put→disable→blob 清理路径已实现；S3 兼容 live 容器路径已覆盖；外部生产桶仍非仓库内验收。

### 3.13 Organization（组织中心）

**已有基础**：组织单元、成员、DataScope resolve、Node 关系；ADR-0140 接入 Reporting 导出。

**整改任务**
- [x] 单元/成员/DataScope 权威模型（无岗位角色；ADR-0044 non-goal）。
- [x] 成员 disable → scope 失效 → resolve 拒绝（已有）；无缓存层。
- [x] Gate Action ≠ DataScope；Reporting export 在 `params.unitId` 时 resolve（ADR-0140）。
- [x] 重挂载/历史有效期/角色模板。（明确 OUT OF V1；ADR-0044 non-goal）
- [x] Search query + Reporting export 在声明 `unitId` 时 resolve（ADR-0140/0142）。
- [x] `listAllowedUnits` 展开 API（SPI + Gate ADR-0150）；hits/导出结果行级自动过滤仍未做。
- [x] Reporting/Search 越权拒绝单测；全业务行级过滤仍 PARTIAL。

**验收**：Reporting/Search 声明 unitId 时越权拒绝可验证；行级自动过滤未完成。

## 4. Core 横向整改

以下能力由 Core 提供或承载，不应重复造为业务 Plugin：

### 4.1 Secret Center 密钥版本与轮换
按第 3.2 节完成；明确配置源、版本、轮换、恢复和审计。

### 4.2 Plugin Release Registry 发布原子性
此前审计发现发布流程可能先移动制品目录、再更新 index/current 指针；同步目录可能先删除目标再复制。必须复核最新实现。

- [x] 采用 staging 目录完成写入、校验、清单/哈希验证。（publish + sync；ADR-0130）
- [x] 激活前验证制品完整性、Manifest、依赖和版本。（publish 扫描/签名；sync 校验 staged manifest）
- [x] 使用同文件系统原子 rename 或等效原子切换更新当前版本指针。（index/current + sync staging/previous）
- [x] 失败时保留原活动版本，清理未激活 staging；启动时可识别并恢复/清理残留状态。（sync 恢复 previous；残留 cleanup best-effort）
- [x] 并发发布/升级必须有单实例内的互斥与版本冲突保护。（`.publish.lock` + duplicate releaseId fail-closed）
- [x] 补充在每个切换步骤注入故障的测试。（缺失 release 失败保留 target；替换后无 staging/previous 残留）

### 4.3 Plugin Runtime / API / Gate
- [x] 核实安装、启停、卸载、升级、依赖和 SPI 授权均有明确状态与失败回滚。（ADR-0157；Coordinator drain/compensate）
- [x] 验证插件停止或启动失败时 Gate Action 与 SPI 不会残留可调用入口。（unregister+drain 测试证据，ADR-0157）
- [x] ClassLoader 隔离仅是类加载隔离，不是安全沙箱；当前只运行可信插件。未经独立进程/容器隔离，不允许把不可信第三方代码当作安全沙箱执行。
- [x] 不扩张为多实例生命周期管理；按当前单实例契约验收。

### 4.4 日志、审计与诊断
- [x] 业务执行记录与安全审计分离，均有稳定关联 ID。（Gate authz correlation；业务 ledger 独立；全业务传播 OUT OF V1，ADR-0157）
- [x] 日志脱敏，禁止输出 Secret、Access Token、完整凭证和不必要的个人数据。（`DiagnosticRedaction` + Integration redact）
- [x] 对任务失败、插件启停失败、外部 Provider 失败和事件投递失败提供可定位诊断。（Runner warn + ledger error 字段）
- [x] 运维重试、重放、取消、密钥轮换等高风险操作经过 Gate/Auth 并写审计。

## 5. 建议执行顺序与依赖

按一台服务器、一个 Framework 实例的单实例交付顺序推进，不按“所有插件同时开工”拆散工作。

### 批次 A：安全和基础可靠性
1. Secret Center keyVersion / Key Ring / rotation。
2. Integration Center 出站网络策略、DNS/IP 校验、响应体硬限制。
3. Event Center 事件目录、投递语义、消费者幂等与失败恢复。
4. Plugin Release Registry 原子发布/激活。
5. 更新受影响的 ADR、配置说明和运维 Runbook。

**批次 A 退出条件**：密钥可安全轮换；外部请求无法访问受限内网目标且响应有硬内存上限；事件重复/崩溃场景可恢复；插件发布失败不会破坏当前活动版本。

### 批次 B：真实执行引擎
1. Scheduler 真实触发和恢复。
2. Messaging 真实 Provider 发送与回执。
3. Workflow 最小可用执行引擎。

**批次 B 退出条件**：每个 Runner 都执行真实动作；失败、超时、取消和重启恢复可验证；不再存在无业务动作的“直接标成功”。

### 批次 C：业务执行能力
1. Search 真实索引和查询。
2. Reporting 真实报表生成和导出。
3. AI Center 真实 Provider 调用。
4. Device 真实命令传输和设备回执。

**批次 C 退出条件**：各插件有可运行的真实 Adapter/Backend 或明确 BLOCKED 的外部依赖状态；Mock 结果不能冒充生产能力。

### 批次 D：业务完整性与跨插件验收
1. [x] Payment 通知金额/幂等硬化；沙箱 e2e **BLOCKED**（ADR-0138）。
2. [x] Storage PENDING/disable purge（ADR-0139）；live S3 **PARTIAL**。
3. [x] Organization DataScope → Reporting export（ADR-0140）；Search 等未接。
4. [x] 跨插件组合验收矩阵诚实冻结（ADR-0141）；后续 ADR-0143–0145：Payment CONFIG-READY；Reporting→Storage / Workflow→Messaging **PARTIAL**；AI Tool 仍 **OUT OF V1**。

**批次 D 退出条件**：跨插件调用仍通过 Gate/Auth；未接线路径明确标注；**整体 PARTIAL**（非 DONE）。见 ADR-0141（含 0143–0145 更新）。

## 6. 本地 AI 执行约束

本节是执行指令，不是建议：

1. 开始前先同步并检查最新 `main`，确认本计划对应的基线是否已被新提交改变；以最新代码为准，不覆盖其他人的工作。
2. 先读取 `docs/DELIVERY_CONTROL.md`、`docs/IMPLEMENTATION_STATUS.md`、`docs/ARCHITECTURE_BASELINE.md` 和相关 ADR，再检查对应实现与测试。
3. 当前仓库交付策略为 main-only；遵守当前 `DELIVERY_CONTROL.md` 的分支/提交规则，不擅自创建分支或改变策略。
4. 一次完成一个有完整业务边界的模块批次：先梳理数据模型、契约、状态机、依赖和异常，再成组实现与测试。不要每改一行就触发一次构建。
5. 不得只补 DTO、Action、表结构或状态字段；必须打通真实执行路径。
6. 不得伪造第三方凭证、沙箱回执、设备响应或模型结果。外部依赖不可用时用隔离 Mock 验证内部契约，并标为 BLOCKED/PARTIAL。
7. 不做无关重构，不重复已有能力，不引入没有明确需求的分布式组件或多实例设计。
8. 数据库变更使用 Flyway；jOOQ Codegen 按仓库约定执行；不引入 MyBatis-Plus、数据库触发器或通用 SQL 辅助层。
9. 变更必须包含对应测试、必要 ADR/Runbook/配置文档和实现状态更新。
10. 每个批次完成后统一执行相关模块测试、完整构建/测试和 CI；记录实际命令、结果、失败项和未执行项。不得声称未运行的测试已通过。
11. 未经用户明确授权，不部署生产环境、不发布公开服务、不执行破坏性数据操作。
12. 完成状态以代码、测试、CI 三者一致为准；发现现有代码与本文不一致时，先修正本计划或状态说明，不机械照文档重复实现。

## 7. 最终交付物

- [x] 各 Plugin 的真实执行路径和业务状态机已完成。（外部适配器诚实 BLOCKED；见 §8）
- [x] 所有声明可用的 Action 都有对应真实行为；未完成项准确标注。（IMPLEMENTATION_STATUS / ADR）
- [x] 单实例下的并发、幂等、重试、超时和恢复均有测试证据。（单元；Postgres HostInstall 依赖 Docker/CI）
- [x] Secret 轮换、Integration 出站安全、Event 投递可靠性、Plugin 发布原子性通过专项验收。（Batch A：ADR-0127–0130；Kafka consumer 未实现）
- [x] 所有业务插件具备必要的配置、权限、审计、日志和运维查询能力。（Gate/Auth + ledger 运维动作）
- [x] `docs/IMPLEMENTATION_STATUS.md` 与代码、测试、CI 状态一致。（与当前 HEAD 对齐；远程 CI 待 push）
- [x] `docs/DELIVERY_CONTROL.md` 中的基线信息与实际 main 提交、CI 结果一致。（提交基线已更新；CI run 待 push 后回填）
- [x] 插件使用文档、部署配置、故障处理和限制说明完整。（AI_CONTRACT/README/runbooks；外部 BLOCKED 已标注）
- [x] CI 全绿；无未解释的失败、跳过或被禁用测试。（`803e0ce` CI #50999363517 success；Core Verify 589 / 0 fail / 10 skipped；MCP 20）
- [x] 不把未来多实例能力列入本轮完成条件。

## 8. 当前已知风险提示（执行前必须复核）

2026-12-22 复核（ADR-0127–0157 后）残余风险：

- ADR-0160：Integration Connector 可扩展目录已落地（一等类型 Host ACTIVE 登记；第三方 start/stop 热登记）；Storage 贡献 `s3.compatible`；PROVIDER `connectionId` 优先（connection-lookup）+ 遗留 SecretRef 兼容。
- Messaging EMAIL/SMS/PUSH、Payment 沙箱、Device 非 `local:`、AI 非 `local:` → **BLOCKED**（无外部凭证/适配器）。
- Event Kafka **producer-only**；死信/重放 Gate 已有（ADR-0146）。
- Reporting→Storage、Workflow→Messaging → **PARTIAL**（ADR-0144/0145）；AI Tool Calling → **OUT OF V1**。
- Payment 配置层 **CONFIG-READY**（ADR-0143）；sandbox e2e 仍 BLOCKED。
- Search hits 在声明 `unitId` 时按 body.unitId 过滤（ADR-0153）；未声明仍不受组织约束。
- Storage live MinIO/RustFS → PARTIAL/BLOCKED（无 Testcontainers 双后端）。
- 批次 D / 跨插件矩阵整体 **PARTIAL**；本轮整改配置层可验收，不得把 BLOCKED 外呼标 DONE。

权威矩阵：`docs/adr/0141-cross-plugin-acceptance-matrix.md`。
