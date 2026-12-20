# 第三方 HTTP 集成流程（Integration Center）

面向 `http.rest` CONNECTION。不兼容旧单体 DSL；缺配置 fail closed。

## 1. 总览

```text
Secret(凭证) ──► CONNECTION ──► Sync 资源模板(method/path/headers)
                                      │
App sync.accept (OUTBOUND) ───────────┼──► Sync job ACCEPTED
                                      │
                         sync.execute ┘──► 远程 HTTP ──► COMPLETED/FAILED + response
```

入站：

```text
对方回调 ──► webhook.accept(+HMAC) ──► [enqueueSync?] ──► Sync INBOUND
         └──► LOCAL runner 完成 webhook / INBOUND Sync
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
4. **sync.accept**：OUTBOUND 必填 `jobId` / `direction=OUTBOUND` / `resourceType` / `request`。
5. **sync.execute**：对 OUTBOUND job 发起远程调用（本切片不自动轮询 OUTBOUND）。

## 3. 请求头怎么设

| 来源 | 用途 |
| --- | --- |
| Secret `authorizationHeader` | 自动设为 HTTP `Authorization`（鉴权/令牌） |
| 模板 `headers` | 业务头：`X-Api-Version`、`Accept` 等；禁止覆盖 `Authorization`/`Host` 等保留头 |
| `connection.invoke` 的 `headers` | 即时调试用；Sync execute 使用模板头，不另开可选覆盖 |

加密相关：

- **传输**：`baseUrl` 须 `https`（或明确的测试 `http`）；无额外应用层加密字段。
- **鉴权**：用 `authorizationHeader`（Bearer / Basic / 对方要求的方案）。
- **入站验签**：配置 `webhookHmacSecret` 后，`webhook.accept` 必须带合法 `signature`。
- **请求体加密 / 响应解密**：Framework 不做；App 在 `sync.accept` 前加密，或后续 Mapping ADR。

## 4. 返回与映射

- execute 后 Sync job 写入 `httpStatus` + `responseJson`（截断规则同 invoke）。
- `get` 可读回响应；**字段映射尚未实现**（ADR 后续）。
- 当前：2xx → `COMPLETED`；非 2xx → `FAILED`（仍尽量落 response）。

## 5. 最小调用顺序（OUTBOUND）

```text
secret.register → connection.create
  → sync.resource.create(resourceType, method, path, headers)
  → sync.accept(jobId, OUTBOUND, resourceType, request)
  → sync.execute(jobId)
  → sync.get(jobId)   # status / httpStatus / responseJson
```
