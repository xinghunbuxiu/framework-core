# Framework 数据库模型收敛审计

- 审计基准：`main` / `358d73599c899338a3c89a66d893e22df887ba18`
- 审计日期：2026-12-14
- 范围：当前迁移链 V1–V37、jOOQ Codegen 接入、域内手写 `*Tables` 映射层。
- 性质：代码与迁移脚本静态审计；未连接线上 PostgreSQL，未核验线上实际行数、Flyway 执行状态或数据内容。

## 1. 结论

当前数据库共 25 张业务表。问题不在于“25 张表太多”，而在于部分概念同时存在于 NodeRelation 和旧授权表，以及 Codegen 之后仍保留多套手写字段别名。

长期目标：

1. Node 是统一主体、类型、属性和关系的事实来源。
2. 具有独立生命周期、安全边界或访问模式的数据可以保留专用表。
3. 同一业务事实只允许一个权威写入模型。
4. jOOQ Codegen 生成的表与字段是数据库结构的唯一 Java 类型来源。
5. 只保留一份可重复生成的 Schema 基线；历史迁移文件在所有部署环境完成切换前不得删除。

## 2. 当前 25 张表逐项判断

| 表 | 当前职责 | 审计判断 |
|---|---|---|
| `fw_node` | 主体身份 | 保留，Node 核心 |
| `fw_node_type` | 主体类型与能力契约 | 保留，Node 核心 |
| `fw_node_attr` | 主体扩展属性 | 保留，Node 核心 |
| `fw_node_relation` | 主体关系 | 保留，统一关系事实来源 |
| `fw_node_relation_audit_event` | 关系变更审计 | 保留，独立审计生命周期 |
| `fw_platform_role_catalog_entry` | 平台内置角色稳定目录映射 | 暂保留；评估能否由版本化平台声明和 Node 元数据替代 |
| `fw_auth_legacy_authorization_migration` | 旧授权数据迁移台账 | 过渡表；迁移验收后归档/退役，不作为运行时授权来源 |
| `fw_auth_human_credential` | HUMAN 登录凭证 | 保留，独立安全生命周期 |
| `fw_auth_human_session` | HUMAN 登录会话 | 保留，独立会话撤销和过期 |
| `fw_auth_human_refresh_token` | HUMAN Refresh Token | 保留，独立轮换与撤销 |
| `fw_auth_client_credential` | SERVICE 凭证 | 保留；不得与 OAuth Client Secret 混为一类 |
| `fw_auth_role_membership` | 旧 HUMAN-Role 成员关系 | 待退役；V24 已迁移到 `AUTH.MEMBER_OF`，仍需核验全部数据和运行时代码 |
| `fw_auth_role_permission` | 旧 Role-Action 权限 | 暂保留；尚未完成到 `AUTH.GRANTS_ACTION` 的迁移 |
| `fw_authz_decision_event` | 授权决策审计 | 保留，与关系变更审计不是同一事实 |
| `fw_app_action_request_review` | App 授权申请审核流程 | 保留候选；它记录审核工作流，不等同于最终授权关系 |
| `fw_auth_oauth_client` | OAuth Client 注册 | 保留；需进一步确认与 App Node 的身份映射边界 |
| `fw_auth_oauth_grant` | HUMAN 对 Client 的授权 | 保留，独立授权生命周期 |
| `fw_auth_oauth_authorization_code` | 一次性授权码 | 保留，独立消费语义 |
| `fw_auth_oauth_access_token` | OAuth Access Token | 保留，独立撤销和过期 |
| `fw_auth_oauth_refresh_token` | OAuth Refresh Token | 保留，独立轮换、Token Family 和撤销 |
| `fw_auth_oauth_pending_authorization` | 待用户确认的授权事务 | 合并候选；与 Authorization Code 生命周期相邻，但不可在未审查并发/CSRF/PKCE 语义前直接合并 |
| `fw_plugin_installation` | 插件版本、制品与安装状态 | 保留，属于安装运行状态 |
| `fw_plugin_node_binding` | 插件贡献与 Node 绑定 | 合并候选；确认其是否只是 NodeRelation 的重复表达 |
| `fw_plugin_service_grant` | Plugin-Service 授权 | 合并候选；若表达主体间授权关系，应优先评估 NodeRelation |
| `fw_runtime_event` | 运行观测事件 | 保留，与授权决策和关系审计的语义不同 |

## 3. 必须先完成的收敛工作

### P0：角色授权只有一个事实来源

当前代码和迁移明确显示：

- HUMAN 与 AUTH_ROLE 的成员关系目标为 `fw_node_relation` / `AUTH.MEMBER_OF`。
- Role 对目标 Node Action 的授权目标为 `fw_node_relation` / `AUTH.GRANTS_ACTION`。
- V23 已将旧记录暂存到迁移台账。
- V24 完成了成员关系转换，但其迁移逻辑没有完成 Role Permission 转换；ADR-0005 也明确记载 Permission 仍在旧表。

完成条件：

1. 对全部旧 Permission 记录解析已注册 Gate Action 和目标 Node Manifest。
2. 转换为精确的 `AUTH.GRANTS_ACTION` 关系，保留原记录 ID、授权人、时间、状态和修订号。
3. 对账源记录数、目标关系数、拒绝/过期记录及授权人归属。
4. Auth 所有读写只访问 NodeRelation。
5. 旧表只在验收完成后由新的迁移退役。

禁止直接删表或仅删除 Java 引用。

### P1：Plugin 关系边界

逐项判断 `fw_plugin_node_binding` 和 `fw_plugin_service_grant` 是否表达 Node 主体间关系。若是，统一迁移到 NodeRelation；若包含安装器专有状态、贡献版本快照或独立撤销协议，则保留其专有数据，但不得重复保存同一授权事实。

### P2：OAuth Pending 与 Authorization Code

审查状态机、CSRF、PKCE、一次性消费、过期清理、并发竞争和审计语义。只有两个记录生命周期可以被一个明确状态机完整表达，才考虑合并。不得仅为减少表数量而合并安全凭证。

### P3：平台角色目录

检查平台角色定义能否成为版本控制下的声明式目录，并通过 Node 的稳定 ID 和类型完成校验。若表仅存声明的重复副本，可以考虑取消；若承担防止 Node ID 漂移的持久约束，则保留。

## 4. Codegen 数据访问规范

当前 `main` 已有生成包 `io.framework.core.jooq`，并有多个手写域别名文件（如 `NodeTables`、`HumanAuthTables`、`OAuthAuthTables`、`PluginTables` 等）。

长期规范：

- 数据库表、字段、主外键结构只从 jOOQ Codegen 生成代码取得。
- 业务 Repository / Service 直接引用生成的 `Tables.FW_*` 或生成表类字段，例如 `Tables.FW_NODE.ID`。
- 不得再手写重复的 `Field<T>` 字段映射、手写 Table/Field 元数据或继续扩展域内 `*Tables` 别名层。
- 普通静态查询使用生成表字段；jOOQ 的 `DSLContext` 查询构造 API 仍然正常使用。
- 只有字段名/表名确实在运行时才确定、JSONB 动态表达式、数据库函数或无法静态建模的 SQL 片段，才允许使用 `DSL.field` / `DSL.table` 等动态构造。
- 动态 SQL 必须参数化；禁止把用户输入直接拼接进 SQL 字符串。
- Codegen 后不得手工修改生成目录；变更 Schema 后运行 `./scripts/jooq-codegen.sh` 并提交生成结果。
- 需要保留少量业务常量时，将其放在对应领域的 Codes/Policy 类中，不得伪装成数据库字段别名。

当前 `*Tables` 文件仍被业务代码静态导入，因此“规范已确定”不等于“代码迁移已完成”。应按模块迁移并删除这些别名类，编译与 PostgreSQL 集成测试通过后才算完成。

## 5. 基线与历史迁移策略

目标是仓库保留一份 Schema-only 基线快照，开发环境不再积累多份手工数据库副本。

- `scripts/jooq-codegen.sh` 在临时数据库应用当前迁移后，导出 `framework-schema-history/src/main/resources/db/baseline/framework-schema.sql`。
- 基线不包含业务数据和 `flyway_schema_history`。
- 基线是当前 Schema 的快照，不是自动替换现有 Flyway 迁移链的许可证。
- 当前 V1–V37 已构成已部署环境可能使用的迁移历史。未完成部署环境切换前，不删除这些迁移文件。
- 只有在确认所有数据库均可从基线重建、备份可恢复、应用版本与基线匹配后，才进行一次明确的迁移链压缩；该操作必须配套新的 Flyway baseline version 和部署步骤。
- 不得在不知道线上 Flyway 实际版本和数据状态时执行 DROP、Flyway clean 或删表。

## 6. 验收清单

- [ ] 25 张表逐表确认归属和唯一事实来源
- [ ] Role Permission 全量迁移到 NodeRelation
- [ ] Auth 读写不再引用旧 Role Membership / Permission 表
- [ ] Plugin 两张关系表完成边界判定
- [ ] OAuth Pending / Authorization Code 状态机审查
- [ ] 平台角色目录完成保留/取消决策
- [ ] 所有手写 `*Tables` 别名层迁移并删除
- [ ] 只有动态 SQL 场景保留 DSL 动态字段/表构造
- [ ] 从空 PostgreSQL 生成基线并验证 Codegen 一致
- [ ] 现有部署数据库备份、迁移版本和基线切换方案核验
- [ ] 完成切换后再清理旧迁移历史和开发数据库副本

## 7. 本次未执行的危险操作

本次静态审计没有访问线上数据库，也没有删除任何迁移文件、表或数据。基线导出脚本只会在开发者主动运行 Codegen 时重建其指定的本地 Codegen 数据库并生成 Schema-only 文件。


## 8. 收敛执行更新（2026-12-14，覆盖上述 P0 旧状态）

本节记录后续实际代码变更；第 2、3 节的 V1–V37 盘点是变更前的历史审计快照，不再代表当前最终 Schema。

### Role 授权收敛

- `AuthRoleService` 的 HUMAN 成员关系与 Role Action 授权统一读写 `fw_node_relation`，关系类型分别为 `AUTH.MEMBER_OF`、`AUTH.GRANTS_ACTION`。
- 研发阶段决定不再迁移旧数据库中的 Role Permission 数据；研发数据库可重建，旧授权记录不作为新基线的数据输入。
- V38 退役 `fw_auth_role_membership`、`fw_auth_role_permission` 和 `fw_auth_legacy_authorization_migration`。这是有意的数据破坏性变更；只适用于可重建的研发数据库。任何含有需要保留授权数据的环境，不得直接应用 V38。
- 删除旧 Permission 迁移服务、状态枚举及其运行时调用；删除 `NodeRelationAuditRepository` 对迁移台账的查询依赖。
- V24 的历史成员关系转换审计现在额外写入 `REVOKE` / `EXPIRE` 终态事件，使 `findTerminalAt` 只需查询关系审计事件。
- 旧迁移脚本 V13、V23、V24 暂留作当前 Flyway 历史链的一部分；后续基线压缩时再整体清理，不再把它们作为运行时授权模型。

### Codegen 规范执行

- `AuthRoleService` 已改为直接使用 `Tables.FW_NODE` 生成字段，并删除 `RoleAuthTables` 别名类。
- `NodeRelationAuditRepository` 已直接使用 `FW_NODE_RELATION_AUDIT_EVENT` 生成字段，不再使用手写静态字段别名或 DSL 字段表达式读取迁移台账。
- `NodeTables` 已移除旧迁移台账表及字段别名。
- CI 已增加从 Flyway 重建临时 PostgreSQL、执行 jOOQ Codegen、再运行 Maven Verify 的步骤；Codegen 生成的 22 张表类型、聚合元数据和 `framework-schema.sql` 已由 CI 自动提交到 main（`10aae38e51d5edbe49eb02d4c83d837722ce0b3f`）。

### 当前最终模型表数

V38 移除 3 张过渡表后，当前 Schema 目标为 22 张业务表。该数量不作为设计约束；未来只有出现独立事实、生命周期或访问模式时才增加专用表。


### Codegen 直接引用清理进度（2026-12-14，续）

- HUMAN、OAuth、Authorization Decision Audit、Node、Plugin 等业务域已删除原有手写 `*Tables` 别名类；Repository / Service 改为直接引用生成表和字段。
- Node 的别名表引用已从 `NodeRepository`、`NodeTypeRepository`、`NodeRelationRepository`、`NodeAttrRepository`、平台初始化和角色目录相关代码中移除。
- `NodeAttrRepository.findByTypeId` 与 `NodeRelationRepository.findLiveBySourceNodeType` 的静态列引用改为 aliased Codegen 表对象的生成字段；不再用 `DSL.field(name(...))` 重建持久化列。
- OAuth Token PostgreSQL 测试的简单表/列断言也改为生成表和字段，避免测试继续复制静态 Schema 元数据。
- `JooqExpressions` 是唯一共享动态表达式工具；其中 `attrText` / `uuidText` 用于 JSONB 动态属性提取和 UUID 文本表达式，不代表持久化列。
- `NodeRelationRepository` 中剩余 `DSL.field(name(...))` / `DSL.table(name(...))` 仅用于递归 CTE 的派生列和 CTE 关系别名；这些列不是数据库持久化 Schema 字段。
- `docs/ENGINEERING_STANDARDS.md` 已明确禁止新增手写 `*Tables` 别名层，并明确 `DSL.field` / `DSL.table` 仅用于真正动态表达式、派生表或 CTE 列。

本阶段剩余验收项：对全仓库生产代码再做一次静态构造审计，并等待包含上述全部变更的最新 CI 完成 Maven Verify。此前 CI #1111 的失败原因为 `NodeRelationRepository` 留有一处已删除临时工具类的旧调用；修复已提交，不能将 #1111 记作通过。


## 9. 全仓库静态 SQL 构造复核（2026-12-14）

本轮以 main 当前文件为准复核生产代码；GitHub 代码搜索索引会保留已删除文件的旧命中，因此对可疑路径逐个读取确认，不把搜索索引命中直接当成现存代码。

### 复核结果

- 已确认 NodeTables.java、PluginTables.java、OAuthAuthTables.java、HumanAuthTables.java、AuthorizationAuthTables.java 均不存在；之前已删除的 Role、Service、Audit、Observability 别名类也不再作为静态 Schema 来源。
- 复核了 HUMAN Session / Identity / Refresh Token、App Principal、Platform Administrator、Framework Action Authorization、OAuth Token / Authorization、Plugin Node Lifecycle / Provisioning 等查询。静态持久化表列已使用 Codegen 生成表及字段。
- NodeAttrRepository 当前直接使用 FW_NODE_ATTR 与 FW_NODE 的生成字段；没有手写列名或字段类型重建。
- JooqExpressions 仅提供 JSONB 属性文本提取与 UUID 文本转换表达式，不声明任何持久化表或列。
- NodeRelationRepository 的动态 SQL 保留项经逐段核对，分类如下：
  - JSONB 关系属性提取、组合唯一键和 CASE 表达式：运行时 SQL 表达式，不是 Schema 字段。
  - edges、reach、reachable：递归 CTE 名称与派生列。
  - DSL.table(name("reachable"))：引用递归 CTE，不是持久化数据库表。
  - field(name("edges", ...))、field(name("reach", ...))、field(name("p", ...))：引用 CTE 派生列，不是持久化数据库列。
- 因此，以上动态构造不应为了形式统一而强制替换成 Codegen 字段；Codegen 只负责真实 Schema，CTE 派生列仍由查询定义。

### 审计边界与交付门槛

- 静态审计没有发现本轮已检查生产查询继续手写静态持久化列映射的证据；这不是对运行时 SQL 执行计划或线上数据库状态的证明。
- 最新代码提交 377d9e5a6286b75ea0d4d22109eccf75ba984670 的 CI #1133 在本次检查时仍处于 queued/pending，Maven Verify 尚未得到成功结论。前一轮 CI #1115 成功不覆盖本轮 HUMAN/OAuth/Plugin 查询修改。
- 因此，本轮静态 SQL 构造审计可记录为完成；整个 Codegen 收敛阶段仍不能标记为最终验收完成，必须等待最新提交对应 CI 成功，并检查 PostgreSQL 集成测试。

## 10. 最终 Codegen / 空库迁移复验（2026-12-14）

本节覆盖第 9 节末尾关于最新 CI 尚未完成的状态。

### Flyway 版本统一

- `scripts/jooq-codegen.sh` 不再单独声明 `FLYWAY_VERSION`，改为执行 Maven 已管理的 `flyway:migrate` 插件目标。
- `framework-core/pom.xml` 中 Flyway 插件及 PostgreSQL 数据库扩展依赖继续由项目 POM / Spring Boot dependency management 管理，避免脚本另行维护一份版本号。
- 修改提交：`7ef1c29ed65a54d3d8d86056549d1f316380a5ff`。
- CI #1136（run ID `49304898846`）完整成功：Codegen、生成文件提交步骤、Maven Verify、Schema 基线与 jOOQ 工件上传、测试夹具构建均成功。

### 空 PostgreSQL 验证

- CI Codegen 使用全新 PostgreSQL 16 容器，从 Empty Schema 执行 Flyway。
- 日志确认 38 个迁移全部成功，数据库到达 V38。
- Maven Verify 的 PostgreSQL Testcontainers 测试也多次从 Empty Schema 执行完整 38 个迁移；日志确认 Flyway validate 成功并应用到 V38。
- 本次没有使用 `baseline-on-migrate` 跳过历史迁移，也没有使用预置 Schema 快照代替迁移链。
- 因此，当前证据支持“空 PostgreSQL 可通过 V1–V38 完整初始化”；不代表已验证任何线上数据库的数据状态。

### Schema 基线可重复性

- CI #1136 再次在独立临时 PostgreSQL 上运行 Codegen 和 Schema-only dump。
- 生成提交步骤执行后，main 没有出现新的生成文件提交；main 上的生成文件与基线保持原内容。
- 复核当前基线为 22 张 `fw_*` 表，不包含三张退役旧授权表，也不包含 PostgreSQL `\restrict` / `\unrestrict` 随机行。
- 结合 #1135 首次清理随机标识后的生成结果与 #1136 第二次独立重建结果，可将当前基线重复生成验证记为通过。

### 当前结论

- jOOQ Codegen 与 Flyway 迁移链：通过。
- 空 PostgreSQL V1–V38 初始化：通过（CI / Testcontainers 范围）。
- 生成 Schema 基线稳定性：通过（两次独立 CI 重建未产生差异）。
- 手写静态 `*Tables` 映射层与静态持久化字段重建审计：本轮已完成。
- Flyway 历史压缩：仍不执行。V1–V38 保留，直到明确所有已部署环境、备份恢复和切换计划；这与只保留一份当前 Schema 快照并不冲突。
## 11. Plugin Node Binding 与 Service Grant 边界审计（2026-12-14）

### 结论

本轮逐项检查 V9、V12、V3 迁移，Plugin Provisioning / Lifecycle / Installation / Runtime Coordinator / Service Grant / Service Access 实现，以及 Plugin Manifest 和 ADR-0006 的 NodeRelation 契约。

| 模型 | 是否迁入 NodeRelation | 决策 | 理由 |
|---|---|---|---|
| `fw_plugin_node_binding` | 否 | 保留专用绑定表 | 它不是 Plugin Node 与业务 Node 之间的授权边，而是 `pluginId + contributionKey -> nodeId` 的稳定身份映射；保存插件贡献键、NodeType 快照和 BOUND/RELEASED 生命周期。pluginId 当前是安装/制品标识，不是 Node UUID。 |
| `fw_plugin_service_grant` | 否 | 保留专用能力授权表 | 它授权插件访问 Framework 注册的 Service API，主体/客体分别是 pluginId 与 serviceId/contractVersion；不是 Role 对某个 Node Action 的授权。Service API 不要求先伪装成 Node。 |

### 1. Plugin Node Binding 的语义

- V9 的主键是 `(plugin_id, contribution_key)`，并对 `node_id` 建立唯一约束；这表达每个插件贡献键稳定映射到一个 Node。
- `PluginNodeProvisioningService` 根据插件 ID 和贡献键生成稳定 Node UUID，并检查 NodeType 必须属于该插件自己的 APP namespace。
- `PluginNodeLifecycleService` 用绑定表确定某插件拥有的完整 Node 集合，统一执行禁用、归档和释放；Node 本身不删除。
- `PluginRuntimeCoordinator` 在安装、恢复、卸载期间依赖此映射将 Manifest contribution 与 Gate Node registration 对齐。

NodeRelation 是两个 Node 之间的业务关系边，不能自然表达插件贡献键、安装器归属映射和绑定释放状态。若为了迁表而人为创建一个 Plugin Node，再建立 Plugin→Contribution Node 关系，会把安装器元数据伪装成业务关系，并增加不必要的 Node 身份和关系策略。因此当前专用表不是重复关系事实，不迁移。

### 2. Plugin Service Grant 的语义

- V12 主键是 `(plugin_id, service_id)`，并保存精确的 `contract_version`、GRANTED/REVOKED、revision 和授权/撤销时间。
- Manifest 的 `requiredServices` 只是插件声明意图，不自动授予权限。
- 平台通过 `PluginServiceGrantService` 单独授予；`PluginServiceAccessService` 只有在 Manifest 声明、平台授权和 Service Registry 版本三者一致时才解析服务。
- ADR-0006 中 `AUTH.GRANTS_ACTION` 的客体是目标 Node，授权对象是该 Node Manifest 中的具体 Action；Plugin Service Grant 的客体是 Framework 内部 Service Contract。两者的信任边界、命名空间、版本约束和执行入口不同。

因此，Service Grant 不是 Role→Node Action 的第二份授权事实。把它改成 NodeRelation 会要求把每个内部 Service Contract 建成 Node/Action，反而混淆 Framework 内部 API 能力与 Gate 面向 Node Action 的授权模型。保留专用表。

### 3. 必须保持的安全边界

1. Manifest 声明不得自动创建 Grant；只有平台管理路径可以授予或撤销。
2. Service 解析必须同时验证 Manifest 声明、持久化 Grant 和 Registry 中的精确契约版本。
3. NodeRelation 继续作为 Node 主体之间关系的唯一事实来源；Service Grant 不得被 Auth Role 授权查询当作 Node Action Grant。
4. Plugin Node Binding 只负责贡献身份和生命周期映射，不得承载 Role、用户或 App 的业务授权。
5. 不因这次“保留专用表”结论而增加 Plugin Node、Service Node 或额外 Relation Type。

### 4. 后续独立改进项（不阻塞本次模型判定）

当前 Service Grant 行记录最新状态和时间，但没有在该表中保留每次 grant/regrant/revoke 的完整历史、操作 HUMAN/平台主体及原因。若管理端需要可追溯的授权操作审计，应单独设计 append-only 审计事件并明确可信操作者来源；不要把操作历史塞进 NodeRelation，也不要把状态表误当成完整审计日志。

另外，`PluginServiceAccessService` 的授权判断目前检查精确 Manifest requirement、Grant 和 Registry；运行时安装/启停由 `PluginRuntimeCoordinator` 与 Gate 生命周期控制。后续应通过集成测试明确验证禁用/卸载后的 Gate 注销与在途调用 drain，不应仅依赖 Grant 的 REVOKED 状态来替代运行时生命周期控制。

### 最终判定

- `fw_plugin_node_binding`：**保留**，属于插件贡献身份映射和生命周期状态，不是 NodeRelation。
- `fw_plugin_service_grant`：**保留**，属于 Framework Service API 的平台能力授权，不是 Node Action 授权。
- 当前没有证据表明这两张表与 NodeRelation 重复表达同一授权事实。
- P1 的两项边界判定完成；不新增迁移、不删表、不改变运行时行为。

## 12. OAuth Pending Authorization 与 Authorization Code 边界审计（2026-12-14）

### 结论

`fw_auth_oauth_pending_authorization` 与 `fw_auth_oauth_authorization_code` **必须继续分表**。两者不是同一授权事务的简单状态字段，而是 OAuth 授权流程中前后相邻、信任条件不同的两个安全对象：

- Pending Authorization：等待 HUMAN 在浏览器会话中作出同意/拒绝决定的短期事务。
- Authorization Code：同意之后签发给 OAuth Client 的一次性兑换凭证。

将它们合并会把浏览器确认阶段的 CSRF/state/session 字段与 Token Endpoint 使用的一次性凭证字段放入同一行，扩大敏感数据的可见范围，并使状态、空值约束和并发消费逻辑复杂化。不能为了减少一张表而合并。

### 1. Pending Authorization 的独立职责

V37 与 `OAuthAuthorizationService.begin/decide` 显示 Pending 记录包含：

- HUMAN Node 与 HUMAN Session 绑定；
- 已校验的 Client、精确 Redirect URI、Resource 和请求 Scopes；
- PKCE S256 Challenge；
- OAuth state；
- CSRF Token Hash；
- PENDING / APPROVED / DENIED / EXPIRED 状态及到期、决定时间。

`decide` 通过 `SELECT ... FOR UPDATE` 锁定请求，并再次核对 HUMAN、Session、状态、有效期和 CSRF Token。拒绝只结束 Pending；批准则在同一事务内创建 Grant、签发 Authorization Code，再将 Pending 标记为 APPROVED。Pending 记录负责证明“谁在什么浏览器会话中确认了哪项授权请求”，不负责 Token Endpoint 的代码消费。

### 2. Authorization Code 的独立职责

V35 与 `OAuthTokenService.exchangeAuthorizationCode` 显示 Code 记录包含：

- 仅保存 SHA-256 Hash，不保存原始 Code；
- 对应 Grant、Client、Redirect URI、Resource 和 Scopes；
- PKCE S256 Challenge；
- expires_at 与 consumed_at。

Token Endpoint 按 Code Hash 查询并行级锁定记录，校验未消费、未过期、Client、Redirect URI、Resource、PKCE 和仍然有效的 Grant/HUMAN Session，再以条件更新写入 `consumed_at` 并签发 Token。一次性消费和兑换竞争属于 Code 自身的生命周期，不能由 Pending 的 APPROVED 状态替代。

### 3. 安全边界与数据保留

- Pending 的 CSRF Hash、state 和 HUMAN Session 绑定只服务于用户确认界面；Authorization Code 不应携带这些浏览器确认凭据。
- Code 是短期、单次兑换凭证，只保留 Hash；不能复用 Pending UUID 作为 Code，也不能把 Code 原文写入数据库。
- Grant 是用户同意后的持续授权事实；Code 只是从 Grant 派生的一次性凭证。二者也不应合并。
- Pending 的终态记录可用于审计确认结果；Code 的 consumed_at 用于阻止重放。清理策略必须分别定义，不应在合表后采用一个统一 TTL。
- `state` 由客户端带回并在 Redirect URI 中返回；CSRF Token Hash 由服务端校验。两者用途不同，不得互相替代。
- 现有实现对 Pending 的 HUMAN Session 绑定和 Code 对 Grant 的绑定是分阶段校验；后续变更不得省略任一阶段。

### 最终判定

- `fw_auth_oauth_pending_authorization`：**保留**，授权确认事务。
- `fw_auth_oauth_authorization_code`：**保留**，一次性 Token 兑换凭证。
- `fw_auth_oauth_grant`：**保留**，持续授权记录。
- P2 合并评估完成；不新增迁移、不删表、不改变 OAuth 状态机。

## 13. Platform Role Catalog 表的保留判定（2026-12-14）

### 结论

`fw_platform_role_catalog_entry` **保留**。它不是第二份角色定义、成员关系或权限表，而是受审查的 Framework 平台角色声明与 Node 身份之间的持久化注册/防漂移约束。

### 证据与职责

- 角色的声明来源是版本控制下的 `platform-role-catalog.json`，当前仅定义 Platform Administrator 与 Developer 的稳定 Node ID、名称、描述和 catalogVersion；不声明成员、权限或 Action Grant。
- `PlatformRoleCatalogRegistrar` 在启动时校验 catalog schema、固定角色集合、键与 Node ID 唯一性，并在单个事务级 advisory lock 下执行 reconciliation。
- 已登记条目必须同时按 roleKey 和 Node ID 命中同一映射，且 catalogVersion 一致；缺失、重映射或版本漂移会阻止启动，不会自动覆盖。
- Node 的实际身份、类型、生命周期和属性仍由 `fw_node` / NodeService 管理；角色成员和授权仍只由 `fw_node_relation` 表达。
- `fw_platform_role_catalog_entry` 通过唯一 Node ID 和 FK 固定声明键到实际 Node 的映射，并作为 NodeService 阻止普通更新/归档平台目录 Node 的受保护登记依据。

### 为什么不删除或改成 Node 属性

单独的 JSON 声明只说明“代码希望存在什么”，不能证明数据库中哪个 Node 已被正式登记为受保护的目录 Node，也不能独立阻止角色键/Node ID 重映射。把标记放进普通 Node attributes 会把安全边界寄托在可变业务 JSON 上，并弱化数据库唯一约束和 FK。

将 catalog entry 建成 NodeRelation 也不合适：catalog entry 不是两个业务 Node 之间的关系，而是平台发布声明与 Node 主键之间的注册映射。

### 边界

- 目录表不得保存角色权限、成员、Action Grant 或业务角色定义。
- 新增平台角色必须通过受审查的版本化声明和显式目录版本变更；不能开放任意运行时自助注册。
- 目录表和 JSON 的内容必须保持严格一致；冲突失败关闭，不允许静默修复。
- App 自有业务角色不进入此表。

### 最终判定

`fw_platform_role_catalog_entry`：**保留**，属于平台发布目录的持久化注册与 Node 保护索引。P3 判定完成；不新增迁移、不删表、不改变角色授权模型。

## 14. Auth 生命周期事件覆盖审计（2026-12-14）

### 审计边界

本节是对当前 main 的代码静态审计，不代表已完成生命周期审计实现。生命周期事件继续写入运行观测设施，但其语义与 Gate 授权决策不同：

- SECURITY_DECISION：一次具体 Gate Action 的身份验证/授权结果。
- AUTH_LIFECYCLE：HUMAN、SERVICE、OAuth 等安全资源的创建、状态变更、轮换、撤销或凭证消费事件。
- fw_node_relation_audit_event：NodeRelation 的关系事实变更历史。

不得用其中一种事件替代另一种。

### 已确认的实现缺口

1. RuntimeEventRecorder.recordAuthEvent 接受自由文本 diagnosticMessage。方法注释虽要求不传 Secret、密码和 Token，但类型系统没有约束调用方；任意异常消息、请求值或凭证内容都可能被误传。应将 Auth 生命周期事件改为固定字段/受控代码，不接受自由文本诊断。
2. recordAuthEvent 在 correlationId == null 时直接丢弃事件。Correlation ID 是关联字段，不是事件成立的前提。缺少关联 ID 的后台操作或入口外认证失败仍应能留下生命周期记录；允许 correlation_id 为空，或由可信入口创建新的关联 ID，不得伪造与其他请求的关联。
3. ServiceCredentialService 未注入或调用 RuntimeEventRecorder。创建、轮换、暂停、恢复、撤销均有状态转换，但当前服务没有对应的生命周期事件。
4. OAuthTokenService.exchangeAuthorizationCode 执行 Code Hash 查询、行锁、PKCE/Client/Redirect/Resource/Grant 检查及一次性消费，但当前没有独立的 OAUTH_CODE_EXCHANGE 成功/拒绝事件。不得记录原始 Code、PKCE Verifier、Client Secret 或 Token。
5. HUMAN Browser Login 已记录成功/拒绝事件；Refresh Token reuse 与 Session family revoke 已有部分事件。事件主体、Session/凭证资源 ID 和所有退出/过期路径仍需继续核验，不能把“已有一条事件”标记为全覆盖。
6. OAuth Consent 有批准/拒绝事件；Grant 因 HUMAN Session teardown 撤销有部分事件。主动 Grant revoke、OAuth Client/Client Secret 创建和轮换等管理生命周期仍需逐项核验。

### 事件字段约束

生命周期事件至少需要稳定的 component、operation、outcome、reasonCode、occurredAt，以及可用时的可信 HUMAN Node / SERVICE Identity Node / App Node / 资源记录 ID / correlation ID / HTTP status。资源 ID 应明确类型，不得将不同类型的 Node ID 混作同一个主体字段。

以下内容一律不得写入 Runtime Event、普通应用日志或审计诊断字段：

- 密码、Client Secret、OAuth Client Secret；
- Access Token、Refresh Token、SERVICE Token、HUMAN Token；
- 原始 OAuth Authorization Code；
- PKCE Verifier、CSRF Token、Authorization Header、Cookie；
- 未经脱敏的异常消息、请求体或用户提交字段。

原因和结果应使用稳定代码，不用自由文本承载安全事实。必要的展示文案应由读取端按代码映射生成。

### 事务与失败语义

- 状态变更与其生命周期审计事件应在同一数据库事务中提交；若审计是该状态变更的合规事实，则审计写入失败必须回滚状态变更，不能静默丢失。
- 登录失败、无效 Token、无效 Code 等认证拒绝路径，不能为了写审计而改变原有认证拒绝结果。审计写入失败需通过独立健康指标/告警暴露，且不得输出敏感异常内容。
- 不应简单把所有 Auth 事件都设为 best-effort。需要先区分“与状态变更同事务的审计事实”和“对外部无效请求的观测事件”。
- 生命周期事件不能代替当前 Gate 授权决策审计的 fail-closed 规则。

### 下一阶段执行顺序

1. 收紧 recordAuthEvent API，去掉自由文本诊断参数；允许缺少 correlation ID 的事件被记录，并增加防敏感数据测试。
2. 为 SERVICE Credential 状态转换增加可信操作者和资源标识事件，覆盖 create/rotate/suspend/resume/revoke。
3. 为 OAuth Authorization Code 兑换增加成功、拒绝和重放事件；只记录 Client ID/Grant ID/Code record ID 等允许的标识，不记录任何凭证原文。
4. 审核 OAuth Client/Secret 与 Grant 主动撤销路径。
5. 审核 HUMAN Session 创建、撤销、自然过期及 Identity 凭证停用/撤销路径。
6. 为每类事件补充 PostgreSQL 集成测试，验证事件与状态事务的一致性、操作者可信来源和敏感字段不落库。

本节记录的是 2026-12-14 的初始静态审计快照，不代表后续实现状态。其后续进展分别见第15节（SERVICE Credential）、第16节（OAuth Authorization Code）、第17节（OAuth Client）和第18节（OAuth Grant）。未被后续章节明确覆盖的项目仍保持待审计，不得从本节的初始缺口描述推断为当前未实现，也不得反向推断为全量完成。


## 15. SERVICE Credential 操作者与事务审计审查（2026-12-14）

### 当前实现证据

- `ServiceCredentialService.create/rotate/suspend/resume/revoke` 执行凭证创建或状态转换，但方法签名没有操作者参数，也没有写入 AUTH_LIFECYCLE 事件。
- `AuthNodeRegistrar` 的 SERVICE Credential 管理 Action 都先调用 `PlatformAdministratorGuard.requireHumanAdministrator(context)`。该 Guard 已验证调用上下文必须是单一 HUMAN 主体，并返回经验证的 HUMAN Node ID。
- 当前各 Handler 丢弃了 Guard 返回的 HUMAN Node ID，再调用不带 actor 的 Service 方法。因此，服务层无法区分实际操作者，也无法将操作人写入持久化审计。
- `create` 的目标 Instance/Identity 是请求中指定的资源目标；它们不是操作者身份。不得把输入中的 Node ID 当作 actor。
- `expireDue` 与 `expireDueForInstance` 是后台自动过期路径，不存在 HUMAN 操作者。它们应明确记录为受控 SYSTEM/AUTH_MAINTENANCE 操作，不能伪造管理员 HUMAN Node ID。
- `RuntimeEventRecorder` 的类级契约是 best-effort，捕获数据库异常后只写固定告警。它不能直接满足凭证状态变更和审计事件同事务提交的要求。

### 设计决策（实施前约束）

1. Gate Handler 将可信 `AuthenticatedContext` 传入服务；服务事务内通过 `requireHumanAdministrator(context)` 再次验证并提取 actor Node ID。HTTP/JSON 输入 Schema 不增加 actor 字段。
2. SERVICE Credential 管理服务必须在事务内部完成：锁定并验证目标凭证 → 校验状态/Revision → 状态变更 → 写入必需的 AUTH_LIFECYCLE 审计事件。审计写入失败必须使整个事务回滚。
3. 必需审计写入不得复用 best-effort recorder 方法。应提供接受当前事务 `DSLContext` 的严格写入路径，或在服务事务中直接调用专用 Repository；不得在独立事务中二次写入。
4. 事件至少记录稳定的 component/operation/outcome/reasonCode、actor HUMAN Node ID、credential record ID、目标 App/Instance/Identity Node ID、发生时间和可用的 correlation ID。必须明确资源类型，不能把 credential record UUID 误认为 Node UUID。
5. 轮换应在同一事务中记录旧 Credential 被撤销及新 Credential 创建；如果只写一条事件，必须明确其操作代表 ROTATE，并同时关联旧、新资源 ID。
6. 自动过期是独立的 SYSTEM 操作；批量过期应定义每个凭证一条事件还是批次事件，并保证状态更新与相应事件原子提交。不得让后台任务伪装成人工操作。
7. 认证请求中的无效 Client ID/Secret、Token 校验失败等属于拒绝观测，不应通过操作者参数伪造 HUMAN actor；这类事件与状态变更审计分开处理，并且不得改变原认证拒绝语义。
8. 直接调用服务的测试和内部调用也必须明确 actor 来源；测试可使用已登记的测试主体，但生产代码不得提供空 actor 或默认管理员回退。

### 初始审查结论（实施前）

当时 SERVICE Credential 生命周期审计尚未实现。该结论是 2026-12-14 初始审查时的状态，已由下方 2026-12-15 实现进度更新取代；最终完成状态仍以最新 CI 验证为准。

### 已确定的持久化审计模型（V40）

为满足凭证状态与审计同事务提交，采用独立追加式表 `fw_auth_service_credential_audit_event`，不复用 best-effort `fw_runtime_event`：

- `credential_id`：本次发生状态变化的凭证记录 ID；不是 Node ID。
- `related_credential_id`：仅 ROTATE 使用，关联轮换后新凭证。
- `actor_type + actor_node_id / actor_system_code`：HUMAN 必须有可信 HUMAN Node ID；SYSTEM 必须有明确系统操作代码，二者互斥。
- `operation + before_status + after_status`：数据库 CHECK 约束固定合法转换；只记录已成功的状态转换。
- `reason_code`：稳定代码，不接受自由文本。
- `app_node_id / instance_node_id / identity_node_id`：明确资源身份类型。
- `correlation_id`：允许为空，不伪造关联。
- `occurred_at`：数据库生成的事件时间。

V40 对 HUMAN/SYSTEM actor 互斥、操作集合、状态值、状态转换和 ROTATE 关联凭证设置数据库约束。该表不保存 Client ID、Secret Hash、Secret 原文或 Token。成功状态转换的事件必须由同一事务内的严格 Repository 写入；写入失败必须回滚状态变化。拒绝请求和认证失败观测继续使用独立 best-effort 运行事件，不写入该成功状态转换表。

当前仅完成 Schema 与模型决策。Service 层接线、自动过期路径、只追加访问边界和 PostgreSQL 同事务测试仍未完成，不得标记为 DONE。


### 实现进度更新（2026-12-15）

V40 已进入服务层接线，原“尚未实现”结论由以下当前实现状态取代：

- `ServiceCredentialService` 的人工管理方法现在接收 `AuthenticatedContext`，并在服务事务内通过 `PlatformAdministratorGuard` 重新验证 HUMAN 平台管理员身份。Gate Handler 传递认证上下文，不再丢弃操作者；请求 Schema 不接受 actor 字段。
- 新增 `ServiceCredentialAuditRepository`，只提供严格 INSERT。它使用与凭证服务相同的 Spring 管理 `DSLContext`；审计写入异常向外传播，不吞掉异常，不调用 best-effort RuntimeEventRecorder。
- CREATE、ROTATE、SUSPEND、RESUME、REVOKE 成功转换均写入 HUMAN 审计事件。ROTATE 事件以旧凭证为 `credential_id`，以新凭证为 `related_credential_id`，表示旧凭证 ACTIVE → REVOKED 的轮换事实。
- 两条自动过期路径（定时 `expireDue` 与创建前 `expireDueForInstance`）统一改为锁定到期记录、逐条更新并逐条写入 SYSTEM/`SERVICE_CREDENTIAL_EXPIRY` 事件；不再批量更新而遗漏审计。创建前过期和新凭证创建在同一个事务中。
- `ServiceCredentialPostgresTest` 增加生命周期事件、轮换关联、自动过期和审计写入失败回滚测试；`HumanGateIntegrationTest` 的直接服务调用改用已登记的管理员测试上下文。

**CI 验证状态（2026-12-15）**：main 当前提交对应 CI run `49440891741` 的 Maven Verify 已完整成功；该运行包含 V40 相关 PostgreSQL 集成测试，因此服务层状态变更、SYSTEM 自动过期和审计写入失败回滚测试均通过当前 CI。V40 应用层严格追加接口已验证，但审计表仍没有数据库级 UPDATE/DELETE 防护；不声称对数据库所有者具备防篡改能力。

## 16. OAuth Authorization Code 兑换审计（2026-12-15）

### 初始缺口

- OAuthTokenService.exchangeAuthorizationCode 原本只锁定并消费 Authorization Code、签发 Access/Refresh Token，没有持久化成功兑换事件。
- 兑换失败抛出 ResponseStatusException 后，默认事务回滚；若在原事务中写拒绝事件，事件也会随事务回滚。
- RuntimeEventRecorder 是 best-effort，不能代替成功兑换与 Code 消费、Token 签发的原子审计。
- 重放需要与普通拒绝区分，且不能记录原始 Code、Code Hash、PKCE Verifier、Authorization Header、Client Secret 或签发的 Token。

### V41 模型与事务边界

新增 fw_auth_oauth_code_exchange_audit_event：

- 记录 authorization_code_id、grant_id、公开 client_id、outcome、reason_code、correlation_id 和数据库生成的 occurred_at。
- outcome 固定为 SUCCEEDED / REJECTED / REPLAYED；重放必须使用 CODE_REPLAYED，成功必须使用 CODE_EXCHANGED。
- Code 与 Grant 记录 ID 必须同时存在或同时为空；无效 Client 身份或不存在的 Code 可以只记录安全的公开 Client ID 和原因代码。
- 表不含原始 Code、Code Hash、PKCE、Client Secret、Authorization Header、Access Token 或 Refresh Token 字段。

事务执行采用两条边界：

1. 成功兑换由 OAuthAuthorizationCodeExchangeCoordinator 创建独立事务；Code 锁定/校验、消费、Token 签发和 SUCCEEDED 事件 INSERT 在同一事务内。审计 INSERT 失败必须回滚 Code 消费和 Token 签发。
2. 拒绝或重放先让兑换事务完整回滚并释放 Code 行锁，再由独立 REQUIRES_NEW 事务写入 REJECTED / REPLAYED 事件。该拒绝审计是 best-effort；写入失败不能替换原始 OAuth 拒绝响应，也不能与持有 Code 行锁的事务形成等待环。

OAuthTokenController 的 Authorization Code 路径已改为调用 Coordinator；Refresh Token 路径保持原有服务入口，本次不扩展其生命周期审计范围。

### 测试覆盖与状态

- PostgreSQL 测试通过 V41 migration 创建审计表。
- 覆盖成功兑换事件、资源/PKCE/Redirect 拒绝事件、Client 认证拒绝、Code 重放事件。
- 增加成功审计 INSERT 失败时 Code 消费与 Token 签发同回滚的测试。
- 增加拒绝审计 INSERT 失败时原始 OAuth 拒绝语义不变的测试。
- 首次验证发现测试断言异常类型不匹配，已修正。CI run `49335500936` 已完整成功；随后 main 当前 CI run `49440891741` 再次完整成功，覆盖 V41 的 PostgreSQL 集成测试。V41 成功兑换原子审计、拒绝/重放独立事务审计，以及两类审计写入失败语义，均通过当前 CI 验证。


## 17. OAuth Client 生命周期审计（2026-12-15）

### V42 审计模型

新增 `fw_auth_oauth_client_audit_event`，专门记录 OAuth Client 管理生命周期的成功状态转换：

- `CREATE`：无状态 → ACTIVE，revision null → 1，reason 固定为 `ADMIN_CREATED`。
- `ROTATE_SECRET`：ACTIVE → ACTIVE，revision +1，reason 固定为 `ADMIN_ROTATED_SECRET`。
- `REVOKE`：ACTIVE/SUSPENDED → REVOKED，revision +1，reason 固定为 `ADMIN_REVOKED`。
- actor_type 固定 HUMAN，actor_node_id 必须引用真实 Node；服务层从可信 `AuthenticatedContext` 经 `PlatformAdministratorGuard` 提取操作者，不接受请求体中的 actor ID。
- 审计写入与 Client 状态/Secret Hash 变更在同一 Spring 数据库事务中执行。审计 INSERT 失败必须回滚对应业务变更。
- 记录公开 client_id、Client 记录 ID、操作者、前后状态、前后 revision、固定 reason code、correlation_id 和发生时间。
- 不记录 Client Secret、Secret Hash、Access Token 或 Refresh Token。

### 代码边界

- `OAuthClientService.create/rotateSecret/revoke/list` 的管理入口接收认证上下文；Service 内部执行平台 HUMAN 管理员校验。
- Gate Handler 只传递已认证上下文和业务参数，不在 Handler 中自行提取并转交一个可伪造的 actor UUID。
- 审计 Repository 只提供严格 INSERT，数据库异常向外传播，不使用 best-effort RuntimeEventRecorder。
- `rotateSecret` 与 `revoke` 使用行锁和 expected revision 校验，避免并发覆盖；审计事件使用同一业务事务。

### 测试与 CI

- PostgreSQL 测试验证 CREATE、ROTATE_SECRET、REVOKE 的操作者、公开 Client ID、状态和 revision 记录。
- 通过数据库约束注入 ROTATE_SECRET 审计 INSERT 失败，验证 revision 与 Secret Hash 均回滚。
- 通过完整 Gate 集成测试验证管理 Action 的调用路径及审计结果。
- CI run `49440891741`（commit `09c77bf148563d0813ed6c3578772cda8fa05411`）完整成功：Codegen、Maven Verify、Schema artifact 与 test fixture 构建均通过。

### 未覆盖范围与下一步

- 当前 Auth 管理 Action 只暴露 OAuth Client CREATE、LIST、ROTATE_SECRET、REVOKE；尚未发现 SUSPEND/RESUME 管理入口。因此 V42 不声称覆盖暂停/恢复操作。
- 数据模型允许 REVOKE 前状态为 SUSPENDED，但这只是状态转换约束，不代表当前已提供暂停功能。
- OAuth Grant 的 Session teardown / Refresh Token reuse 撤销路径与管理端主动撤销仍需独立审计；不得用 Client 生命周期审计代替 Grant 生命周期审计。
- 审计表没有数据库级 UPDATE/DELETE 防护；当前只保证应用 Repository 不暴露修改/删除入口，不声称抵御数据库所有者直接篡改。
- OAuth Client 生命周期审计的 CREATE、ROTATE_SECRET、REVOKE 范围：**CI 验证通过**。OAuth Client 全部可能状态操作的审计覆盖：**尚未完成**。


## 18. OAuth Grant 生命周期审计（2026-12-15）

### V43 审计模型

新增 `fw_auth_oauth_grant_audit_event`，记录 Grant 创建和已实现的系统撤销路径：

- `CREATE`：HUMAN 同意后创建 ACTIVE Grant；操作者是通过已认证 HUMAN 上下文得到的 HUMAN Node，原因码固定为 `HUMAN_CONSENT_APPROVED`。
- `REVOKE_SESSION`：HUMAN Session family teardown 导致 ACTIVE Grant → REVOKED；actor 为 SYSTEM，系统代码与原因码固定为 `HUMAN_SESSION_TEARDOWN`。
- `REVOKE_REFRESH_FAMILY`：Refresh Token 重放或轮换竞争触发 Grant/Token Family 撤销；actor 为 SYSTEM，系统代码固定为 `OAUTH_REFRESH_SECURITY`，原因码仅允许 `REFRESH_REUSE_DETECTED` 或 `REFRESH_ROTATION_CONFLICT`。
- 每条事件明确关联 Grant ID、公开 Client ID、HUMAN Node ID、HUMAN Session ID、actor、前后状态、固定原因码、correlation ID 和发生时间。
- 数据库 CHECK 约束限制 HUMAN/SYSTEM actor 互斥关系及三类事件的合法状态转换与原因码。
- 表不保存 Authorization Code、Code Hash、Access Token、Refresh Token、Client Secret、Secret Hash 或 PKCE 数据。

### 服务层事务边界

- `OAuthAuthorizationService.decide` 在 HUMAN 批准授权的同一事务中创建 Grant、写入 CREATE 审计、创建 Authorization Code 并完成 Pending Authorization 状态变更。审计 INSERT 失败会回滚整笔批准事务。
- `OAuthTokenService.revokeGrantsBoundToHumanSession` 锁定该 Session 下 ACTIVE Grant，逐条更新并逐条写入 REVOKE_SESSION 事件；Access/Refresh Token 撤销与 Grant 及审计处于同一事务。不能使用批量 Grant 更新后再补审计。
- Refresh Token 重放/轮换竞争调用专用 Grant 撤销方法；Grant 状态、Access Token、Refresh Token Family 撤销与 REVOKE_REFRESH_FAMILY 事件参与同一 refresh 事务。refresh 入口对 OAuth 拒绝异常使用既有 noRollbackFor 语义，确保安全撤销事实在返回拒绝响应时仍提交。
- 专用 `OAuthGrantAuditRepository` 只提供严格 INSERT；异常向上抛出，不吞掉异常，不依赖 best-effort RuntimeEventRecorder。
- 相关操作不接收外部传入的 SYSTEM actor 字段；系统操作者由固定内部调用路径确定。

### PostgreSQL 测试与 CI

- 覆盖 HUMAN consent 创建事件及 actor/Grant/Session/Client 关联。
- 覆盖 Refresh Token 重放撤销事件及固定原因码。
- 覆盖 Session teardown 逐条撤销事件。
- 分别通过数据库 CHECK 故障注入验证 Grant 创建、Refresh Token 重放撤销、Session teardown 撤销在审计 INSERT 失败时回滚业务状态。
- CI run `49443322257`，commit `a75438428dcce245184a2ea697c80155a890d1f5`，完整成功：jOOQ Codegen、Maven Verify、Schema artifact 和 test fixture 构建均通过。

### 明确未覆盖的范围

- 当前未发现 HUMAN 主动撤销某个 OAuth Grant 的独立管理 Action。V43 不代表主动撤销功能已经存在。
- OAuth Grant 的自然过期目前通过时间条件阻止使用；未证明存在将 Grant 状态改写为 EXPIRED 的定时状态转换，因此 V43 不声称覆盖自然过期状态事件。
- 当前 refresh 相关系统撤销路径记录 Grant 状态变更；Token Family 的所有 Token 记录通过 revoked_at 撤销，但审计事件的主资源是 Grant，不逐个 Token 生成独立审计事件。
- V43 没有数据库级 UPDATE/DELETE 防篡改策略；只追加边界目前由应用 Repository 不暴露更新/删除接口保证。
- V43 覆盖的 CREATE、Session teardown revoke、Refresh Token reuse/conflict revoke：**CI 验证通过**。Grant 全部生命周期及主动撤销：**尚未完成**。


## 19. HUMAN Session 生命周期审计（2026-12-15）

### V44 审计模型

新增 `fw_auth_human_session_audit_event`，记录 HUMAN Session 的创建与撤销：

- `CREATE`：成功登录后创建 ACTIVE Session，actor 为该 Session 所属 HUMAN Node，原因码 `LOGIN_SUCCEEDED`。
- `REVOKE / USER_LOGOUT`：HUMAN 使用已验证 Access Token 主动退出。
- `REVOKE / SESSION_REPLACED`：浏览器登录时，使用先前 Refresh Token 终止旧 Session。
- `REVOKE / REFRESH_REUSE_DETECTED` 与 `REFRESH_ROTATION_CONFLICT`：Refresh Token 安全检测触发的 SYSTEM 撤销，系统代码固定为 `HUMAN_REFRESH_SECURITY`。
- 事件关联 Session ID、HUMAN Node ID、Credential record ID、actor、前后状态、reason code、correlation ID 和发生时间。
- HUMAN actor 必须是 Session 所属 HUMAN Node；SYSTEM actor 不允许带 HUMAN Node actor ID。V44 CHECK 约束显式要求 HUMAN actor_node_id 非空并与 human_node_id 相等。
- 不保存密码、Password Hash、Refresh Token、Token Hash 或 Access Token。

### 服务层与事务边界

- `HumanSessionService.create` 在创建 Session 的事务内写入 CREATE 事件；`HumanTokenService.issue` 的 Session 创建、Refresh Token 首次签发与 Session 审计处于同一事务。
- 主动退出改为将已验证的 `AuthenticatedContext` 传入 `HumanTokenService.revokeSession`；服务层从上下文取得 HUMAN Node 与 Session ID，并在撤销前再次验证二者归属关系，不接受外部 actor UUID。
- 使用 Refresh Token 退出或登录时替换旧 Session 时，服务层通过 Token Hash 查找对应 Session，再从持久化 Session 记录确定 HUMAN actor；调用路径分别使用固定 `USER_LOGOUT` / `SESSION_REPLACED` reason。
- Refresh Token 重放/轮换竞争路径使用受控 SYSTEM actor 与固定 reason code。
- Session 状态更新、Refresh Token Family 撤销、OAuth Grant/Token 撤销和相应 Session 审计写入在同一事务中。审计 INSERT 失败必须回滚该次 Session teardown；不使用 best-effort RuntimeEventRecorder 替代。
- 删除了原来重复的 `HumanSessionService.revoke` 更新入口，统一由 Session family teardown 承担 Session、Refresh Token 和 OAuth Grant 撤销。

### PostgreSQL 测试与 CI

- 覆盖 Session CREATE 的 HUMAN actor、Session/Identity/Credential 关联和固定 reason。
- 覆盖 HUMAN Access Token 主动退出、旧浏览器 Session 替换、Refresh Token 重放 SYSTEM 撤销。
- 通过数据库 CHECK 故障注入，验证 Session 创建失败时 Session 与 Refresh Token 首次签发一并回滚。
- 验证主动退出审计写入失败时 Session 与 Refresh Token 状态回滚。
- 验证 Refresh Token 重放触发的 SYSTEM Session 审计写入失败时 Session 保持 ACTIVE、当前 Access Token 仍有效、Refresh Token 状态不被部分撤销。
- 所有测试夹具在清理 Session 前先清理引用 Session 的 OAuth Grant audit 和 HUMAN Session audit 记录。
- CI run `49454786512`，commit `d5859644f3c544b1b8cef4c595e7f65544d3a75d`，完整成功：jOOQ Codegen、Maven Verify、Schema artifact 与 test fixture 构建均通过。

### 明确未覆盖的范围

- HUMAN Refresh Token 的每一条 ISSUE、ROTATE、REVOKE 凭证记录尚无独立 token-level audit；V44 记录的是 Session 生命周期，不等同于 Refresh Token 生命周期台账。
- HUMAN Credential 的创建、暂停、撤销、密码重置、失败尝试与锁定状态变更仍需单独审计可信操作者和事务边界。
- Session 到达 `expires_at` 后由在线校验拒绝使用；当前未发现自然过期时将状态改写为 EXPIRED 的后台转换，因此 V44 不声称覆盖 EXPIRED 状态事件。
- Session audit 表没有数据库级 UPDATE/DELETE 防篡改策略；应用 Repository 只暴露 INSERT，不声称抵御数据库所有者直接修改。
- V44 覆盖的 Session CREATE、USER_LOGOUT、SESSION_REPLACED、Refresh Token security revoke：**CI 验证通过**。HUMAN 身份凭证与每个 Refresh Token 的全生命周期审计：**尚未完成**。


## 20. HUMAN Credential 生命周期审计边界审查（2026-12-15）

### 当前代码事实

- `HumanIdentityService.create` 同时创建 HUMAN Identity Node 与一个 PASSWORD Credential record。当前唯一生产调用点是 `InitialPlatformAdministratorProvisioner`；没有公开的 HUMAN 自助注册 API。该创建路径的真实操作者是受控的初始平台管理员 Provisioning 流程，不应伪造 HUMAN 操作者。
- 原有 `HumanIdentityService.suspend/revoke/get` 内部方法已移除：它们没有生产调用点，也没有 Gate Action / HTTP 管理端点，且没有可信操作者边界。当前没有 HUMAN Credential 的管理查询、暂停或撤销 API。测试中通过 SQL 准备 SUSPENDED 状态仅用于验证认证拒绝行为，不代表生产管理能力。
- 当前没有 HUMAN Password Reset / Password Rotation 服务操作。
- `authenticatePassword` 在认证失败时递增 `failed_attempts`，达到策略阈值后写入 `locked_until`；成功认证时重置失败次数和锁定时间，并更新 `last_authenticated_at`。V46 已为首次锁定和到期后成功解锁增加严格持久化审计；每一次未达到锁定阈值的失败尝试仍由登录观测事件处理，不逐次写入 Credential lifecycle 台账。
- 浏览器登录 Controller 已记录 LOGIN_OK / LOGIN_FAILED 的 best-effort AUTH_LIFECYCLE 事件；JSON `/auth/human/login` 原先没有对应事件。本轮已在 `HumanTokenController` 补齐 JSON 登录成功/拒绝事件，使用通用原因码，不记录 identifier、password、Password Hash 或 Token。
- 登录观测事件与 Credential 状态变更审计是不同事实。RuntimeEventRecorder 仍是 best-effort 观测，不能替代 Credential 状态变更的严格同事务审计。

### 设计约束与下一步

1. Credential 是绑定到 HUMAN Identity Node 的安全凭证记录，不因“万物皆 Node”就自动将每个密码凭证拆成独立 Node；当前 `fw_auth_human_credential` 的独立记录边界是合理的。
2. 在新增 Credential 管理 Action 前，先确定操作面与 actor 来源。CREATE 当前来自 SYSTEM 初始管理员 Provisioning；未来 SUSPEND/REVOKE/RESET_PASSWORD 等管理操作必须在 Service 内接收可信 `AuthenticatedContext` 并通过 `PlatformAdministratorGuard`，不能信任请求体 actor ID。
3. 未发布的 suspend/revoke/get 方法已移除。未来若正式发布 Credential 管理 Action，必须由 Service 接收可信 `AuthenticatedContext` 并通过 `PlatformAdministratorGuard`；不得把请求体 actor ID 或固定 SYSTEM actor 伪装成真实操作者。
4. 对 `failed_attempts` 与 `locked_until`，区分每次失败登录观测、首次进入锁定状态和锁定到期后的成功解锁。V46 只对 LOCK / UNLOCK 状态转换写入严格台账；每次失败请求不重复写入该表。锁定到期本身是时间条件，不会自动写 EXPIRED 事件。
5. Password Reset / Rotation 尚不存在，本阶段不预先设计没有业务入口的迁移字段或事件。
6. JSON 登录入口已补齐 AUTH_LIFECYCLE 事件；HUMAN Refresh Token 的 token-level ISSUE/ROTATE/REVOKE 严格事务台账由 V45 实现；HUMAN Credential 的 CREATE/LOCK/UNLOCK 严格事务台账由 V46 实现。JSON Refresh 与 Browser Refresh 的成功轮换观测是否需要额外 best-effort 事件，仍应与严格凭证审计分开评估。

### 当前判定

HUMAN Credential 的 CREATE/LOCK/UNLOCK：**V46 已实现并通过 CI**。SUSPEND/REVOKE、密码重置/轮换和完整管理员管理 API：**尚未实现**。


## 21. HUMAN Refresh Token 生命周期审计（2026-12-15）

### V45 审计模型

新增 `fw_auth_human_refresh_token_audit_event`，以每条 Refresh Token 为审计主资源，覆盖：

- `ISSUE`：Session 创建后首次签发 Refresh Token，HUMAN actor 为 Session 所属 HUMAN Node，`NULL → ACTIVE`，原因码 `SESSION_CREATED`。
- `ROTATE`：旧 Token `ACTIVE → ROTATED`，事件通过 `related_token_id` 关联新签发的 Token，HUMAN actor 为 Session 所属 HUMAN Node，原因码 `REFRESH_TOKEN_ROTATED`。
- `REVOKE / USER_LOGOUT`：HUMAN 主动退出时，对仍处于 ACTIVE 的 Token 逐条记录撤销。
- `REVOKE / SESSION_REPLACED`：新浏览器 Session 替换旧 Session 时，对旧 Token Family 逐条记录撤销。
- `REVOKE / REFRESH_REUSE_DETECTED` 与 `REFRESH_ROTATION_CONFLICT`：安全检测导致 Token Family 撤销，SYSTEM actor 固定为 `HUMAN_REFRESH_SECURITY`。
- 每条事件关联 Token ID、替换 Token ID（仅 ROTATE）、Session ID、HUMAN Node ID、actor、前后状态、reason code、correlation ID 和发生时间。
- CHECK 约束严格限制 HUMAN/SYSTEM actor 形态、操作与状态转换、reason code；唯一索引防止同一 Token 重复写入相同 operation。
- 不保存 Refresh Token 原文、Token Hash、Access Token、密码或其他凭证秘密。

### 服务层与并发事务边界

- `HumanRefreshTokenAuditRepository` 只提供严格 INSERT；数据库异常向上传播，不吞异常、不使用 best-effort RuntimeEventRecorder。
- `HumanRefreshTokenService.issue` 锁定 ACTIVE Session，在插入 Token 后同事务写入 ISSUE；审计失败会回滚 Token 插入及同事务中的 Session 创建。
- `rotate` 先通过 Token Hash 定位 Token/Session，再按固定顺序锁定 Session、Refresh Token。Session Family revoke 同样先锁 Session 再按 Token ID 顺序锁定 ACTIVE Token，避免 rotate 与 revoke 使用相反的锁顺序。
- 旧 Token 状态更新、新 Token 插入、ROTATE 审计在同一事务；审计 INSERT 失败回滚旧 Token 状态与新 Token 插入。
- HUMAN Logout、Session replacement、Refresh Token reuse/conflict 对 Token Family 的状态变更采用逐条更新、逐条写入 REVOKE 审计，避免批量更新后无法证明每条 Token 的审计完整性。
- Session、Refresh Token Family、OAuth Grant 与 Token 撤销仍在同一个事务边界内；V45 Token 审计失败会使整体撤销事务回滚。
- 生产服务按 Session → Token 的顺序取得行锁；不要在后续代码中引入 Token → Session 的反向锁序。

### PostgreSQL 测试与 CI

- 覆盖 ISSUE、ROTATE、HUMAN Logout、Session replacement、Refresh Token reuse 对应的 token-level audit。
- 通过数据库 CHECK 约束故障注入，分别验证 ISSUE、ROTATE、HUMAN REVOKE 与 SYSTEM reuse-revoke 的审计 INSERT 失败会回滚 Token/Session 状态。
- 测试确认 Refresh Token 原文与 Hash 不进入审计表。
- V45 当时的 PostgreSQL 集成测试 `HumanIdentityPostgresTest` 为 16 项；后续 V46 扩展至 21 项。V46 当前完整验证为 Core 338 项、MCP 19 项全部通过。
- V45 PostgreSQL 故障注入与生命周期断言在 CI run `49457174430` 完整通过；移除事务内 best-effort RuntimeEventRecorder 的清理提交在 CI run `49457451393` 完整通过。
- CI run `49457049436`，commit `4945c095c81f0d6c04a023afa7e1bd22549cb6d0`，完整成功：jOOQ Codegen、Maven Verify、Schema artifact 与 test fixture 构建均通过。

### 明确未覆盖的范围

- HUMAN Credential（密码凭证）的管理员 SUSPEND/REVOKE、密码重置/轮换仍未完成；CREATE/LOCK/UNLOCK 已由 V46 覆盖，见第20及23节。
- Refresh Token 到达 expires_at 后目前由在线校验拒绝；尚未发现后台把 Token 状态持久化改为 EXPIRED 的流程，因此 V45 不声称覆盖自然过期状态转换。
- V45 是 HUMAN Refresh Token 台账，不覆盖 OAuth Refresh Token 的独立 token-level ISSUE/ROTATE/REVOKE。
- V45 审计表没有数据库级 UPDATE/DELETE 防篡改策略；应用 Repository 只暴露 INSERT，不声称抵御数据库所有者直接修改。
- V45 的 ISSUE、ROTATE、HUMAN/SYSTEM REVOKE：**CI 验证通过**。HUMAN Credential 生命周期与 Refresh Token 自然过期状态转换：**尚未完成**。


## 22. OAuth Consent / Code Exchange / Refresh 与 Session teardown 串行化（2026-12-15）

### 锁顺序

统一把 HUMAN Session 作为 OAuth 授权生命周期操作的第一层串行化锁：

1. `OAuthAuthorizationService.begin/decide`：先锁定并校验 HUMAN Session，再操作 pending authorization / 创建 Grant。
2. `OAuthTokenService.exchangeAuthorizationCode`：先从 Code/Grant 读取 Session 引用，再锁 HUMAN Session，之后锁 Authorization Code 并执行兑换。
3. `OAuthTokenService.refresh`：先从 Refresh Token 读取 Session 引用，再锁 HUMAN Session，之后锁 OAuth Refresh Token。
4. `OAuthTokenService.revokeGrantsBoundToHumanSession`：先锁 HUMAN Session，再锁 Grant 并撤销相关 Token。
5. `HumanRefreshTokenService` 的 Session teardown 同样先锁 HUMAN Session，再处理 HUMAN Refresh Token 和 OAuth Grant。

这样，退出/安全撤销与 Consent、Code Exchange、Refresh 对同一 HUMAN Session 的操作会串行执行，避免并发时在 teardown 扫描之后又插入新授权 Token。

### 授权有效性复核

`OAuthTokenService.activeGrant` 不再只检查 Grant、Client 和 Session；每次 Code Exchange / Refresh 还重新检查：

- Session 当前仍为 ACTIVE 且未过期；
- HUMAN Credential 当前仍为 ACTIVE；
- Session 记录的 Credential revision 与 Credential 当前 revision 一致；
- HUMAN Node 当前仍为 ACTIVE；
- Session 记录的 Identity revision 与 Node 当前 revision 一致。

`OAuthAuthorizationService` 的 begin/decide 也在 Session 锁内检查 Credential / Identity 当前状态及 revision，防止凭证已暂停或身份已变更后继续完成授权同意。

### 验证

- OAuth Refresh 在 Credential 暂停或 Credential/Identity revision 不匹配时拒绝，且不消费原 Refresh Token。
- Authorization Code 在 Credential 暂停后拒绝兑换，Code 保持未消费，不签发 Access Token。
- OAuth Consent 在 Credential 暂停后拒绝批准，不创建 Grant 或 Authorization Code。
- 完整 CI run `49459533083` 通过：Codegen、Maven Verify、Schema artifact 与 test fixture 构建成功。

### 仍需保持的边界

- HUMAN Credential 的 suspend/revoke 内部服务方法已移除；当前没有公开 Gate 管理 Action。未来新增时必须通过可信 HUMAN 管理员上下文授权。
- 未来 Credential 管理操作若要正式发布，必须在 Service 内验证可信 HUMAN 管理员，并遵循 Session → Credential → Identity 的锁顺序；同时定义如何撤销该 HUMAN 的所有 Session、OAuth Grant 和 Token Family。
- OAuth Grant 的用户主动撤销 Action / RFC 7009 `/oauth/revoke` 仍未实现。


## 23. HUMAN Credential 生命周期审计（2026-12-15）

### V46 审计模型

新增 `fw_auth_human_credential_audit_event`，覆盖当前真实存在的 Credential 生命周期转换：

- `CREATE`：Provisioning 创建 HUMAN Identity Node 与 PASSWORD Credential 后，在同一事务写入事件。actor_type 为 SYSTEM，系统代码固定为 `HUMAN_IDENTITY_PROVISIONING`，原因码 `IDENTITY_PROVISIONED`。
- `LOCK`：连续密码失败达到认证策略阈值时，Credential 的 `locked_until` 从未锁定/已过期变为新的未来时间。actor_type 为 SYSTEM，系统代码固定为 `HUMAN_AUTHENTICATION_POLICY`，原因码 `FAILED_ATTEMPTS_THRESHOLD_REACHED`。
- `UNLOCK`：锁定时间到期后，用户再次成功通过密码认证，服务清除 `locked_until` 并重置失败次数。actor_type 为 SYSTEM，系统代码固定为 `HUMAN_AUTHENTICATION_POLICY`，原因码 `SUCCESSFUL_AUTHENTICATION_AFTER_LOCK_EXPIRY`。
- 事件记录 Credential ID、HUMAN Node ID、actor、操作、前后 Credential status、前后 failed attempts、前后 locked_until、固定原因码、correlation ID 和发生时间。
- 不保存 identifier、Password、Password Hash、Access Token、Refresh Token 或 Token Hash。
- 不为每一次未达到锁定阈值的失败尝试重复写入 Credential lifecycle 表；登录结果仍由 AUTH_LIFECYCLE 观测事件记录。RuntimeEventRecorder 是 best-effort 观测，不替代 LOCK/UNLOCK 的严格事务审计。

### V47 Schema 约束修正

- 初始 V46 CHECK 曾把锁定阈值数值写入数据库约束，与 Java 认证策略重复定义。
- V47 调整 CHECK：LOCK 只验证失败次数按一次递增、锁定时间被设置且晚于此前锁定时间；UNLOCK 验证失败次数归零、原锁定时间存在且新锁定时间为空。
- 锁定阈值由认证策略代码决定，不再在数据库 CHECK 中复制数值常量。Schema 只约束事件形态和状态转换，不绑定策略阈值。

### 服务层事务与边界

- `HumanCredentialAuditRepository` 只提供严格 INSERT；审计写入异常不吞掉，必须使对应 Credential 事务回滚。
- `HumanIdentityService.create` 在插入 Credential 后同事务写入 CREATE。该方法当前唯一生产调用点是 `InitialPlatformAdministratorProvisioner`；因此 actor 明确为 SYSTEM Provisioning，不伪造 HUMAN 管理员。
- `authenticatePassword` 在失败次数达到阈值并写入 LOCK 时，同事务追加 LOCK 事件；审计失败使失败计数和锁定写入一并回滚。
- 锁定到期后成功认证时，失败计数归零、清除 `locked_until` 与 UNLOCK 事件同事务提交；审计失败则认证状态更新回滚。
- 原有无调用方、无 AuthenticatedContext、无管理员 Guard 的 `suspend/revoke/get` 服务方法已移除。当前不提供 HUMAN Credential 管理 API；未来若发布管理 Action，必须在 Service 内执行平台 HUMAN 管理员校验并记录真实 HUMAN actor。
- `HumanSessionService.create` 在创建 Session 的事务中重新锁定并校验 Credential 与 HUMAN Node 的 status、revision、locked_until，防止密码认证完成后 Credential 被锁定或 Identity/Credential revision 变化，仍使用旧 principal 创建 Session。
- 当前 LOCK/UNLOCK 不递增 Credential revision，也不主动撤销已存在的 Session / OAuth Grant；其语义是阻止新的密码认证。若未来决定锁定时同时终止已登录会话，必须定义 Session → Credential → Identity 锁顺序，并在同一事务撤销 Session、Refresh Token Family 与 OAuth Grant。

### PostgreSQL 测试与 CI

- 覆盖 Provisioning CREATE 事件与 actor、Credential、HUMAN Node 关联。
- 覆盖失败次数达到策略阈值时 LOCK、锁定到期后成功认证时 UNLOCK。
- 通过数据库 CHECK 故障注入验证 CREATE、LOCK、UNLOCK 审计失败时 Credential / Identity 状态回滚。
- 覆盖认证成功后 Credential revision 变化、Identity revision 变化或 Credential 被锁定时，旧 principal 不能创建 Session。
- 修复所有引用 Credential 的测试夹具清理顺序：先清理 Credential audit，再清理 Credential；涉及 Node reset 的测试也先清理相关审计。
- `HumanIdentityPostgresTest`：21 项全部通过；Core：338 项全部通过；MCP：19 项全部通过。
- CI run `49461689897` 完整成功：jOOQ Codegen、Maven Verify、Schema artifact 与 test fixture 构建通过。V46/V47 Schema 与最新 Credential / Session 实现均已通过空库迁移及 Codegen。

### 尚未覆盖

- HUMAN Credential 的管理员 SUSPEND/REVOKE、密码重置/轮换尚未提供 Gate Action 或服务层管理入口。
- 锁定到期本身不产生自动 EXPIRE 事件；只有到期后成功认证才写 UNLOCK。
- 每次失败尝试的逐次持久化审计未实现；当前只对登录结果写 best-effort AUTH_LIFECYCLE 观测，对 LOCK/UNLOCK 写严格事务台账。
- Credential audit 表没有数据库级 UPDATE/DELETE 防篡改策略；应用 Repository 只暴露 INSERT，不声称抵御数据库所有者直接修改。
- V46/V47 覆盖的 CREATE、LOCK、UNLOCK：**CI 验证通过**。Credential 管理 API、密码变更与会话因锁定而撤销：**尚未完成**。
