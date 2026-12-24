# App 编写约定（面向新人 / 第三方 App）

- Relates to: ADR-0010, ADR-0038, ADR-0109, DELIVERY_CONTROL APP-01
- Audience: 编写 **App**（业务端）的工程师与 AI；**不是**写 `io.framework.*` 插件

Framework 把通用能力做成一等插件；App 经 Gate 组装业务。目标是：**少写平台胶水，多写/多配自己的领域**。第三方大量 App 是一等公民；第三方可执行**插件**仍不在 v1 沙箱范围（见 ADR-0109）。

## 0. 一分钟心智模型

```text
机构组织/人员（共用）── organization + Auth
        │
        ├── 你的 App A（业务数据只在你这边）── SERVICE → Gate → payment/device/…
        ├── 你的 App B（另一套业务数据）
        └── …
```

| 你该做的 | 你不该做的 |
|---|---|
| 声明 Manifest permissions（精确 Gate action id） | 把门店树塞进支付/设备表 |
| 申请 `APP.GRANTS_ACTION`，按版本升级重批 | 以为声明 permissions 就自动有权 |
| 调用时传入不透明 `scopeRef` / id | Maven 依赖 `framework-plugin-*` |
| 用 `GET /gate/catalog` 发现 EXTERNAL actions | 调用 INTERNAL actions |
| 业务订单/厨单/档案放在 App 自己的库 | 要求 Core 为你的业态建表 |

## 1. 编码之前清单

1. 明确 App 身份：`appCode` / App Node（平台侧注册）。
2. 列出需要的 Gate actions（先查 catalog，再写 Manifest）。
3. 选定 **能力包**（§5），确认机构已安装对应一等插件。
4. 约定与本机构其他 App 的：**共用组织**、**隔离业务库**（ADR-0109）。
5. 准备 Manifest：生产走资产注册中心适配器（现状 **EXTERNAL-BLOCKED**，见
   `docs/runbooks/APP_MANIFEST_PRODUCTION_RESOLVER.md`）；隔离开发见下方 **沙箱 resolver**（ADR-0110）。

## 2. 第一条成功调用（推荐顺序）

1. **环境**：可调用的 Core（含已安装的相关插件）+ 平台管理员。
2. **沙箱 Manifest（隔离 Core 必做）**：设置
   `FRAMEWORK_AUTH_APP_MANIFEST_SANDBOX_ENABLED=true`（切勿用于生产）。
   默认 **open mode**：任意 App Node 可拿到
   `auth.app-action-request.submit` ∪ 当前全部 EXTERNAL actions；
   version=`sandbox-1`，hash=`a`×64。
   多 App 权限隔离用 **file mode**：
   `FRAMEWORK_AUTH_APP_MANIFEST_SANDBOX_MANIFEST_FILE=/path/to.json`
   （样例：`classpath:META-INF/framework/app-manifest-sandbox.example.json`）。
3. **身份**：创建 SERVICE 凭证 → Client Credentials 换 SERVICE token。
4. **探路**：`GET /gate/catalog`（或 MCP `tools/list`）确认目标 action 存在。
5. **试音**：若开启 test fixture，先调 `framework.test.echo`（见 `FRAMEWORK_TEST_ENVIRONMENT.md`）。
6. **控制台**：`https://framework-test-console.pages.dev`（需指向你的隔离 Core；凭证仅留在浏览器内存）。
   读取 Catalog 后可查看 packs 完整性；完整 pack 可在控制台显式填写 Manifest version 后
   执行 `submit-pack`（ADR-0112；不会默认填 `sandbox-1`）。
7. **授权**：按 Manifest 提交 action request（或 submit-pack）→ 管理员 review → 获得 grant
   （沙箱 open mode 的 version/hash 必须写成 `sandbox-1` / `a`×64）。
8. **业务**：`POST /gate/invoke`；带上机构 scope（单位 Node id / 约定 opaque ref）。

卡在「一直 503/403」时，优先查：沙箱/生产 `AppManifestResolver` 是否配置、grant 是否绑定**当前** Manifest version+hash、插件是否 ACTIVE、SPI 是否已 grant 给插件（那是插件侧，不是 App 侧）。

## 3. Manifest 与授权（必读）

- 协议 schema：`a2-protocol` App Manifest；完整资产生命周期在 App/资产注册中心，**不**在 Framework 建第二套全量 Manifest 库（ADR-0010）。
- Framework 端口：`AppManifestResolver.resolveCurrent(appNodeId)`。
- `permissions[]` = **精确** Gate action id；无通配。
- 声明 ≠ 授权；运行时还要：当前 Manifest 仍声明该 action + 已批准 request 的 version/hash 仍匹配。
- 发新版 Manifest → 旧 grant **失效**，需重新申请审批。

**开发沙箱（ADR-0110）**：仅 `framework.auth.app-manifest-sandbox.enabled=true`。
生产禁止开启；未配生产适配器时 fail closed 是特性，不是 bug。

## 4. 一机构多 App

- **共用（PLATFORM_SHARED，ADR-0168）**：组织树、成员、DataScope、登录身份；
  Event 类型目录 / outbox / 订阅（平台总线词汇，全局 id）。谁能调用仍靠 Gate 授权。
- **隔离（APP_OWNED，ADR-0167）**：各 App 业务材料默认互不可见（Core `AppScope` + Host `(owner, id)`）；
  以及对本 App 批准的 Gate grants（`APP.GRANTS_ACTION` 等关系——注册后由平台安排）。
- **默认拒绝**：对 APP_OWNED 材料，访问非己 → 不允许（等同不存在），**除非**平台另有显式授权关系。
- **绑定能力时**：payment / device 等 USES 使用调用方传入的 `scopeRef`；推荐与机构单位 Framework Node 对齐（UUID scope），避免跨 App 裸业务键冲突。
- **停用一个 App**：`APP.SUSPENDED`；不要为此拆掉共用组织。

## 5. 能力包（Pack）— catalog 投影 + 批量申请

Pack 是冻结的能力依赖集合（ADR-0111）。`GET /gate/catalog`（schemaVersion=**2**）返回
`packs[]`：`complete=false` 时 `actions` 为空并列出 `missingCapabilities`（**无部分配方**）。

| Pack id | 典型产品 | 必需 capability（action 首段） |
|---|---|---|
| `pack.baseline` | App 起步 | organization |
| `pack.dining` | 点餐 / 收银 | organization, payment, device, event, secret |
| `pack.kms` | 厨显 / 厨管 | organization, device, event |
| `pack.hcis` | 后厨 / 供应链协同 | organization, integration, storage, event, scheduler |
| `pack.care` | 养老 / 照护 | organization, workflow, messaging, storage, scheduler |

批量申请（仍须管理员 review，**不**自动批准）：
`auth.app-action-request.submit-pack`，入参 `packId` + `manifestVersion`。
pack 不完整或无可申请 EXTERNAL action → 422。未知 packId → 404。

管理员收尾（ADR-0113）：
- `auth.app-action-request.list-pending`：必填 `appNodeId`/`page`/`size`
- `auth.app-action-request.review-batch`：非空去重 `requestRelationIds` + `decision`；任一失败整批回滚

安装与单 action 细节见各插件 JAR 内 `META-INF/framework/README.md`（`plugin.docs.*`）。

### 复制级调用链（点餐收银示意）

```text
配 payment 账户 + bind-scope(scopeRef=单位Node)
→ payment.order.accept
→ payment.order.prepay / charge-code
→ 展示调起 / 扫码
→ payment.order.ingest-notify（或渠道回调进 Gate）
→ payment.order.get
```

厨显侧用同一机构 `scopeRef` 解析 device，经 event 收订单变更；**厨单模型在 KMS App**，不在 Framework。

## 6. 组合规则（ADR-0038）

- 只依赖 `framework-api` 契约思想：HTTP/MCP 调 Gate，不编译依赖插件实现。
- 需要「门店树回落」时，在 **你的 App** 里算好有序 `scopeRefs[]` 再调 `device.resolve` / 支付绑定。
- 禁止：把 HCIS 库存树写进 payment 账户行；禁止：App 之间偷偷共用未授权的 Gate action。

## 7. 发现与文档入口

| 需求 | 入口 |
|---|---|
| 有哪些 EXTERNAL action / pack 是否 complete | `GET /gate/catalog`（schemaVersion 2） |
| 按 pack 批量申请 | `auth.app-action-request.submit-pack` |
| 某插件怎么装/授什么权 | `plugin.docs.list` / `plugin.docs.get` |
| 写一等插件（不是 App） | `docs/PLUGIN_AUTHORING.md` |
| 多 App 租户契约 | ADR-0109 |
| 支付/设备等业务路径 | 各插件 README + 对应 runbook |

## 8. 验收建议（新人 DoD）

- [ ] SERVICE 能拿到 catalog  
- [ ] echo（若启用）或任意已授权 action 一次成功 invoke  
- [ ] Manifest 升级后旧 grant 失效、新 grant 可用  
- [ ] 两 App 同机构：能读到共用组织；业务数据与 grants 互不泄漏  
- [ ] 未授权 action 被稳定拒绝（有审计）

## 9. 明确不做（避免期望错位）

- Framework 不提供点餐菜单/厨单/照护档案表结构。  
- Framework 不在 v1 运行不可信第三方插件代码。  
- 低代码页面编排属于 Studio/业务宿主，不是 Core Gate 的替代。
