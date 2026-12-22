# 第三方 HTTP 集成流程（Integration Center）

面向 `http.rest` CONNECTION。不兼容旧单体 DSL；缺配置 fail closed。

**Connector 目录（ADR-0160）**：`framework.integration.connector-catalog` 为内核共享 SPI。第三方已授权插件可在 `start` 登记自己的 `connectorId`、在 `stop` 注销，**无需重启 Core**。一等内置类型由 Host 在插件 ACTIVE 时登记：`http.rest`（Integration）、`s3.compatible`（Storage）。`integration.connector.list` 反映当前进程内已登记类型。Connection 可选非密 `configJson`（endpoint 等）；凭证仍只经 `secretRef`。Storage S3 PROVIDER 优先挂 `connectionId`（经 `connection-lookup` 解析）；遗留 `credentialSecretRef` 仍可用。

## 1. 总览

```text
Secret(凭证) ──► CONNECTION ──► Sync 资源模板(method/path/headers/query)
                      │              │
                      │         Sync 字段映射(request/response 规则)
                      │              │
App sync.accept (OUTBOUND) ──────────┼──► Sync job ACCEPTED
                                     │
                        sync.execute ┘──► 映射 request → 远程 HTTP → 映射 response
                                              → COMPLETED/FAILED + responseJson
```

入站：

```text
对方回调 ──► webhook.accept(+HMAC) ──► [enqueueSync?] ──► Sync INBOUND
         └──► LOCAL runner：须 mapping → 应用 response 规则 → COMPLETED(+responseJson)
```

## 2. 配置步骤

1. **Secret**（`SYS/SECRET`）明文 JSON，Gate 永不回显：
   ```json
   {
     "baseUrl": "https://partner.example.com",
     "authorizationHeader": "Bearer <token>",
     "webhookHmacSecret": "<optional for inbound HMAC>"
   }
   ```
2. **CONNECTION.create**：`connectorId=http.rest`，`secretRef` 指向上一步。
3. **sync.resource.create**：每个 `resourceType` 一条模板，必填：
   - `method`：`GET|POST|PUT|PATCH|DELETE`
   - `path`：以 `/` 开头；可用 `{orderId}`，值来自 Sync `request` 顶层字段
   - `headers`：JSON 对象，**必填**（无额外头时显式传 `{}`）
   - `query`：JSON 对象，**必填**（无查询参数时显式传 `{}`）；值可为字面量或 `{page}` 占位符
4. **sync.mapping.create**：同一 `resourceType` 必填（OUTBOUND execute 与 INBOUND LOCAL 硬依赖）：
   ```json
   {
     "request": [
       { "op": "copy", "from": "orderId", "to": "id" },
       { "op": "const", "to": "source", "value": "framework" }
     ],
     "response": [
       { "op": "copy", "from": "data.tradeNo", "to": "channelTradeId" }
     ]
   }
   ```
   - `request` / `response` 数组必填，可为 `[]`（空 = 原样透传 request / 不写 mapped）
   - OUTBOUND：`request` 在 HTTP 前；`response` 作用于对方响应体
   - INBOUND：仅用 `response` 作用于 Sync `requestJson`（对方载荷 → App 形态）
   - 算子：`copy` / `const` / `coalesce`；缺路径 fail closed
5. **sync.accept**：OUTBOUND 必填 `jobId` / `direction=OUTBOUND` / `resourceType` / `request`；
   受理前硬校验 mapping（及 OUTBOUND 的资源模板）已存在（ADR-0122）。webhook `enqueueSync=true`
   同样要求 mapping 已存在。
6. **sync.execute**：对 OUTBOUND job 发起远程调用；INBOUND 由 LOCAL runner 自动完成。
7. **webhook.fail / sync.fail**：显式 ACCEPTED→FAILED（ADR-0125；revision 守卫），用于放弃卡住的账本。
8. **connection.delete**：软禁用；若仍有 ACCEPTED webhook/Sync → 拒绝（ADR-0124）。
9. **sync.mapping/resource.delete**：该 `resourceType` 仍有 ACCEPTED Sync → 拒绝（ADR-0126）。

## 3. 请求头怎么设

| 来源 | 用途 |
| --- | --- |
| Secret `authorizationHeader` | 自动设为 HTTP `Authorization`（鉴权/令牌） |
| 模板 `headers` | 业务头：`X-Api-Version`、`Accept` 等；禁止覆盖 `Authorization`/`Host` 等保留头 |
| 模板 `query` | 查询参数；`{name}` 从 Sync `request` 顶层展开；缺占位符 fail closed |
| `connection.invoke` 的 `headers` | 即时调试用；Sync execute 使用模板头，不另开可选覆盖 |

加密相关：

- **传输**：`baseUrl` 须 `https`（或明确的测试 `http`）；无额外应用层加密字段。
- **鉴权**：用 `authorizationHeader`（Bearer / Basic / 对方要求的方案）。
- **入站验签**：配置 `webhookHmacSecret` 后，`webhook.accept` 必须带合法 `signature`。
- **时间窗（可选）**：同 Secret 下可带 `timestampEpochSeconds`；出现时校验 ±300s（ADR-0151）；缺省跳过。
- **重复投递**：同一 `eventId` 再次 accept → `accepted=true`、`duplicate=true`，不二次 fan-out。
- **请求体加密 / 响应解密**：Framework 不做；App 在 `sync.accept` 前加密，或在 mapping `const`/`copy` 中放入已处理字段。

## 4. 返回与映射

- OUTBOUND execute 后 Sync job 写入 `httpStatus` + `responseJson`：
  - `body`：原始响应文本
  - `mapped`：仅当 `response` 规则非空且 body 为 JSON 对象时写入
  - `failureKind`：非 2xx 时写入（`RATE_LIMITED` / `UPSTREAM_5XX` / `UPSTREAM_4XX` / `UPSTREAM_OTHER`，ADR-0152）
- 2xx → `COMPLETED`；非 2xx → `FAILED`（仍尽量落 response）。
- 传输失败（超时/DNS/网络）：抛 `http.rest[KIND]:…`，job 保持 `ACCEPTED`（可再 execute；非幂等勿盲目重试）。
- Framework **不**自动重试；全量/增量/水位线/分页 Sync **OUT OF V1**。
- 非 JSON 对象响应却配置了非空 `response` 规则 → fail closed。
- INBOUND LOCAL 完成后写入 `responseJson`（无 `httpStatus`）：
  - `body`：原始 `requestJson`
  - `mapped`：`response` 规则非空时写入；缺 mapping 行 → FAILED。

## 4.1 状态机（摘要）

| 对象 | 状态 |
| --- | --- |
| CONNECTION | ACTIVE → DISABLED（delete） |
| Webhook | ACCEPTED → COMPLETED \| FAILED |
| Sync job | ACCEPTED → COMPLETED \| FAILED |

## 5. 最小调用顺序（OUTBOUND）

```text
secret.register → connection.create
  → sync.resource.create(resourceType, method, path, headers, query)
  → sync.mapping.create(resourceType, spec{request,response})
  → sync.accept(jobId, OUTBOUND, resourceType, request)
  → sync.execute(jobId)
  → sync.get(jobId)   # status / httpStatus / responseJson(.mapped)
```

放弃卡住的 OUTBOUND：`sync.fail(jobId, expectedRevision)` 后再 `connection.delete`。

## 6. 基础闭环范围

`http.rest` Integration 基础（ADR-0026…0126）已闭环：凭证、连接、webhook、Sync 账本、模板、映射、execute、显式 fail、删除守卫。

**不在本基础内**（后续立项）：OUTBOUND 进程内自动轮询 execute、重试/退避 UI、非 `http.rest` connector、请求体应用层加解密、旧单体 DSL。
