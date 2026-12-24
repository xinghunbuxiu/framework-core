# Framework Core Implementation Status

- Repository: `xinghunbuxiu/framework-core`
- Branch: `main` only
- Reconciled against code: ADR-0167 Core AppScope — Messaging/Storage/Device/Payment/Integration/Reporting + Workflow/Search/AI/Scheduler（V126；local HostInstall green；CI pending）。
- Reconciled on: 2026-12-24
- Latest documentation decision: ADR-0167 (Core isolation + platform relations; plugins no tenancy); ADR-0166; ADR-0165; ADR-0164; ADR-0163; ADR-0162; ADR-0161 CallerApp; ADR-0160 connector catalog; production AppManifestResolver EXTERNAL-BLOCKED (ADR-0010)
- Production deployment: not authorized
- Remediation plan: `docs/BUSINESS_PLUGIN_REMEDIATION_PLAN.md` — 配置层收口 + CI 绿；外部 BLOCKED 仍诚实标注

This is the current implementation ledger. Older checkpoint prose previously appended to this file is superseded by this matrix. Accepted architecture decisions remain in `docs/adr/`; delivery sequencing remains in `docs/DELIVERY_CONTROL.md`.

Status meanings:
- **DONE**: implementation, acceptance tests, and CI are verified for the stated scope.
- **PARTIAL**: useful implementation exists, but one or more explicit acceptance conditions remain.
- **NOT STARTED**: no implementation is present.
- **BLOCKED**: implementation requires a concrete external contract or authorization not yet available.
- **OUT OF V1 SCOPE**: explicitly excluded from the v1 deliverable; not a claim that the capability exists.

## 1. Core domain

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| Node identity and CRUD | DONE | Node create/read/update/status, optimistic revision, logical tombstone and active-state checks |
| NodeType registry and validation | DONE | Versioned NodeType schemas, relation-rule validation, compatibility checks against live relations |
| Node attributes | DONE | JSON Schema validation and versioned writes |
| Node archival lifecycle | DONE | Archive metadata, revision protection, read-only behavior, dependent checks, Gate unregister and active-state guard; restore is intentionally outside v1 |
| Protected Node/NodeType/Node-attribute administration | DONE | 17 management actions are registered on `SYS/PLATFORM`; every action requires HUMAN authentication, exact Framework action authorization and an in-handler Platform Administrator check. Direct `NodeController`, `NodeTypeController`, and `NodeAttrController` routes were removed. Core administration grants are provisioned explicitly and cannot be granted to non-Platform-Administrator roles. PostgreSQL integration tests cover denial, administrator access, audit evidence and route removal. |
| Relation model | DONE | Directed relations, source-NodeType-scoped uniqueness/cardinality, directional cardinality, cycle rules, validity boundaries, actor/declarer provenance, relation mutation audit |
| Relation concurrency | DONE | PostgreSQL tests cover uniqueness, outgoing/incoming ONE_TO_ONE cardinality and reverse-edge acyclic races using transaction-scoped advisory locks |

## 2. Identity, authentication and authorization

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| HUMAN identity and credentials | PARTIAL | Normalized identity, PBKDF2 password hashing, authentication, lockout and self-service password change are implemented. Password change requires the current password, records HUMAN-attributed audit, increments credential revision and revokes all sessions, refresh tokens and session-bound OAuth grants. Administrator reset/recovery and credential suspend/revoke remain out of scope. |
| HUMAN sessions and access tokens | DONE | Online validation against current identity, credential, session and revision state; logout revokes the session |
| HUMAN refresh tokens | DONE | Opaque hashed tokens, rotation, replay detection and token-family/session revocation |
| OAuth Authorization Code + PKCE | DONE | Auth-owned client registry, exact redirect/resource binding, HUMAN consent/session binding, PKCE S256, one-time authorization-code exchange and opaque hashed access/refresh tokens |
| OAuth token introspection | DONE | Online validation checks token, grant, client, HUMAN session, credential/identity status and revisions, expiry, revocation, and exact protected-resource URI |
| OAuth token revocation (RFC 7009) | DONE | `POST /oauth/revoke` accepts token, optional client authentication and token-type hint; response is no-store and revocation is client/grant bound. Controller and PostgreSQL service behavior are covered by the current CI run |
| OAuth delegated HUMAN for MCP | DONE (unit) | Gate-audience-bound one-time assertions; MCP `X-Delegated-Human-Authorization`; expired-row purge ADR-0158 |
| SERVICE credentials and tokens | DONE (runtime and credential lifecycle audit) | Platform-Administrator-only Auth Gate actions create/rotate/suspend/resume/revoke/get credentials; Client Credentials token issuance; signed 300-second SERVICE access token with online credential and identity validation. Secret is returned only on create/rotate. Create/rotate/suspend/resume/revoke and persisted expiry transitions have dedicated audit records with the validated HUMAN administrator or constrained SYSTEM actor. Failed authentication is not a credential-state mutation and remains in security/runtime evidence rather than the credential lifecycle table. |
| Dual-principal Gate authentication | DONE | SERVICE and HUMAN tokens remain independent; required principals are enforced separately and cannot substitute for one another |
| AUTH_ROLE Nodes and memberships | DONE | Protected role catalog; HUMAN membership and exact action grants use the shared Relation model; platform-owned grant boundary + audit ADR-0159 |
| Framework action authorization | DONE | Exact target Node + exact action checks; App grant and HUMAN role grant are independent; current validity and Node/App lifecycle are checked; App actions additionally require the current trusted Manifest declaration and a grant bound to the same Manifest version + SHA-256 |
| Platform Administrator protection | DONE | Reserved role catalog and protected SYS/AUTH actions; first administrator provisioning is a controlled runbook, not public self-registration |
| App action request/review/grant/revoke | DONE | Gate-protected submission and administrator review; submission/review resolve the current App Manifest; request records immutable version + SHA-256; approval creates an exact action grant; rejection creates no grant; revoke closes the effective grant |
| App suspension/resume | DONE | Platform Administrator actions; suspended Apps cannot use SERVICE tokens or grants; credentials/grants are not silently destroyed |
| Canonical App Manifest version binding | PARTIAL | `framework-api` defines `AppManifestResolver`; Framework checks App identity, current version, exact action declaration and SHA-256 at request, review and runtime. Grants are ineffective when the current version/hash differs from the approved request. The production adapter to the authoritative external App registry remains unconfigured; without it App actions fail closed. |
| App Manifest sandbox resolver (App DX) | DONE | ADR-0110; `DevSandboxAppManifestResolver` open/file modes behind `framework.auth.app-manifest-sandbox.enabled` only; startup WARN; documented in `APP_AUTHORING.md` / `FRAMEWORK_TEST_ENVIRONMENT.md`. Not a production registry. |
| Gate catalog packs + submit-pack | DONE | ADR-0111; catalog schemaVersion 2 with `capability`/`packs`; incomplete packs expose no actions; `auth.app-action-request.submit-pack` fails closed on incomplete/empty packs; MCP/console require v2. |
| App action list-pending + review-batch | DONE | ADR-0113; admin `list-pending` requires appNodeId/page/size; `review-batch` rejects empty/duplicate ids and rolls back on any failure; console pending table wired. |
| App authoring + multi-App tenancy contract | DONE (docs) | ADR-0109; `docs/APP_AUTHORING.md`; packs as doc index; shared org / isolated business+grants; third-party Apps vs first-party plugins clarified |
| Legacy V13 role-permission conversion | PARTIAL | Legacy records are staged and a relation-backed conversion service exists; operator-triggered execution and full source/target reconciliation remain. This is only required when importing a database containing legacy V13 permission rows; fresh installations do not create such business grants. |

## 3. Gate and audit

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| Gate action registration and dispatch | DONE | Registered action lookup, input/output schema validation, active Node check and fixed invocation pipeline |
| External/internal boundary | DONE | External invocation rejects INTERNAL actions before authentication |
| In-process atomic Gate/Auth publication | DONE | Immutable snapshot publication, atomic batch registration, rollback on invalid contribution |
| In-process invocation draining | DONE | Per-Node admission closure and in-flight leases; plugin provider close waits for local drain |
| Multi-instance Gate/runtime consistency | PARTIAL | Gate registry and invocation leases are process-local. No durable peer propagation, per-instance participation or distributed invocation drain. Multi-instance runtime is unsupported. |
| Authorization decision audit | DONE | ALLOW/DENY events, correlation ID, SQL-scoped HUMAN/App/admin reads, bounded pagination and stable ordering |
| Auth identity/credential lifecycle audit | PARTIAL | V40–V46 + V49 OAuth refresh ISSUE/ROTATE audit + V52 password-change audit are implemented. Remaining: natural expiry without a persisted lifecycle transition (session/grant); general WORM/retention out of scope. |
| Relation mutation audit | DONE | Successful relation mutation actor/declarer provenance is recorded transactionally |
| General audit retention/export/WORM | NOT STARTED | No general event-retention, immutable export or WORM policy. These are not implied by the current authorization-decision audit. |

## 4. Plugin and release architecture

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| framework-api public SPI | DONE | Plain Java API artifact; no Spring or persistence dependency |
| Plugin package scanner | DONE | Metadata/schema/API/dependency/provider declaration validation, SHA-256 sidecar checks and dependency ordering |
| Provider loading and classloader lifecycle | DONE | Isolated classloader and provider/manifest contribution validation; trusted first-party plugins only |
| Content-addressed artifact persistence | PARTIAL | Immutable SHA-256 artifact storage and verification exist, but the production adapter is local-filesystem based |
| Plugin installation lifecycle | DONE (single instance) | Durable installation state, Node provisioning, provider start, atomic Gate publication, disable/uninstall and local drain |
| Plugin startup recovery | DONE (single instance) | Active installations recover from verified stored artifacts; recovery fails startup rather than exposing a partial active set |
| Cross-instance plugin lifecycle | OUT OF V1 SCOPE | v1 supports one active Core instance; ADR-0013 requires distributed artifact/lifecycle/drain acceptance before horizontal scale-out |
| Independent plugin artifact example | DONE | framework-test-plugin is a separate Maven JAR depending only on framework-api; the package script creates its SHA-256 sidecar |
| Plugin packaged docs + authoring | DONE (unit) | ADR-0069; scanner requires README.md + AI_CONTRACT.md; `docs/PLUGIN_AUTHORING.md` + templates |
| Plugin packaged docs Gate read | DONE (unit) | `plugin.docs.list\|get`; SERVICE-auth; content from verified artifact store |
| General plugin release automation | PARTIAL | ADR-0075/0077/0085/0090/0091/0130；文件系统注册表发布+原子 sync 已齐；HTTP/OCI 远程协议仍属后续 |
| Plugin release-manifest publisher signature | DONE (unit) | ADR-0085; `release-manifest.sig` Ed25519 over raw manifest bytes; verify-if-present + sign CLI |
| Plugin publisher key lifecycle | DONE (unit) | ADR-0090; `fw_plugin_publisher_key` + Gate register/list/revoke；验签合并配置 CSV |
| Plugin release registry publish | DONE (unit/script) | ADR-0091/0130; 不可变 `releases/<id>` + `index.json`/`current`；publish 文件锁互斥；sync staging/previous 原子切换；CLI + CI smoke |
| Packaged plugin docs Chinese language | DONE (docs) | ADR-0084; README/AI_CONTRACT/authoring/templates 以简体中文为规范正文 |
| Selective Core + Plugin deployment | DONE (unit) | ADR-0071; `SelectiveReleasePlanner`/`Assembler` expand JAR deps, copy closure, re-scan fail-closed; `scripts/assemble-selective-release.sh` |
| Plugin release-manifest provenance | DONE (unit) | ADR-0075; assemble writes `release-manifest.json`; verify-if-present on `FirstPartyPluginReleaseSource` |
| CI first-party release assemble smoke | DONE (unit/script) | ADR-0077/0091; assemble+verify+registry publish/sync smoke; CI artifact upload |
| Third-party/untrusted plugin execution | OUT OF V1 SCOPE | In-process classloaders are not a security sandbox. v1 is first-party/trusted only; arbitrary third-party code requires a separate process boundary and protocol. |

## 5. Agent integration and developer verification

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| REST Gate invocation | DONE | `POST /gate/invoke` is the canonical protected invocation boundary; optional UUID `X-Correlation-ID` is validated and propagated into the authorization audit record |
| Authenticated external Gate action catalog | DONE | `GET /gate/catalog` schemaVersion 2: SERVICE token; active EXTERNAL actions with capability/nodeType/schemas; frozen `packs[]` projection (ADR-0111); `no-store`; INTERNAL/inactive excluded |
| Direct Core management HTTP boundary | DONE | Direct Node/NodeType/Node-attribute management controllers are removed. The only supported management path is the protected Gate action set; unauthenticated direct-route regression tests return 404. |
| Platform administrator continuity | DONE (code; live deployment acceptance pending) | Main commit `572b882e19e5f07e5280d1391ada50f8b21d3aa4` enforces serialized last-administrator protection, permanent-only administrator memberships, permanent retention of any HUMAN identity with administrator history, persistent one-shot bootstrap state shared by both bootstrap paths, and startup fail-closed validation. PostgreSQL concurrency and lifecycle acceptance tests pass. Production deployment remains unauthorized pending isolated live acceptance. |
| MCP Streamable HTTP adapter | DONE (server code; live acceptance pending) | Separate framework-mcp Spring Boot module uses Java MCP SDK 2.2.1, stateless Streamable HTTP, explicit origin/host validation, exact-resource OAuth introspection, `mcp:tools` scope enforcement, server-side SERVICE identity, and one-time Gate-audience-bound `delegated_human` assertions through `X-Delegated-Human-Authorization` for actions requiring both SERVICE and HUMAN. Direct HUMAN Gate authentication remains unchanged. Live deployed browser/MCP smoke remains pending. |
| MCP protocol/security acceptance | DONE | SDK-client tests cover discovery/list/call, Gate 403 mapping to MCP tool error, invalid input rejected before Gate dispatch, correlation and principal forwarding; invalid Host/SERVICE token filter tests pass |
| Static integration test console | PARTIAL | Cloudflare Pages production deployment is successful. Console supports HUMAN login/refresh/logout, Platform-Administrator SERVICE credential provisioning, SERVICE token issuance, REST Gate and MCP calls; catalog packs + submit-pack (ADR-0112); pending list + review-batch (ADR-0113); credentials remain in page memory and test-environment confirmation is required. Live browser smoke against the user's deployed Core/MCP remains. |
| Dedicated test Node/plugin | PARTIAL | framework-test-plugin is a separate API-only Maven artifact and the framework-test-fixture profile creates its NodeType and installs framework.test.echo at startup. Package/checksum generation is CI-verified; live profile startup and echo invocation remain for isolated deployment acceptance. |
| CORS origin policy for test console | DONE | Core CORS uses an explicit configured HTTP(S) origin allowlist with wildcard origins rejected; MCP requires explicit origins and allowed hosts, validates Host/Origin before calling Core, and exposes correlation IDs. Core preflight allow/deny integration tests pass. |

## 6. Verification baseline

- Current code commit `b02caec7fcb6d8c39ad19b361606c913510f3846`: GitHub Actions CI run #1355 / `49479423502` succeeded on 2026-12-15. Maven Verify reported 359 Core tests + 19 MCP tests = 378 total, zero failures, zero errors, zero skipped.
- The run regenerated jOOQ from a fresh PostgreSQL 16 database using Flyway migrations through V50, verified the generated schema baseline, uploaded the schema/jOOQ artifact, and built the diagnostic plugin JAR plus SHA-256 sidecar.
- OAuth Token PostgreSQL tests cover V49 OAuth Refresh Token lifecycle audit, V50 delegated assertion persistence, sequential/concurrent replay, and independent consumption surviving an outer business rollback.
- Gate/MCP regression tests verify platform-owned actions cannot be granted to non-administrator roles and HUMAN-only actions are omitted from MCP tool discovery.
- CI workflow also validates the test-console JavaScript and shell scripts.
- ADR-0011 records the distributed consistency contract; ADR-0013 freezes the supported v1 topology as single-instance and defers scale-out.
- ADR-0012 records the MCP and test-console integration boundary.

A successful build does not complete a row unless the stated acceptance behavior is tested. An ADR or interface definition alone is not implementation evidence.

## 7. First-party capability plugins (2026-12-17)

| Capability | Status | Verified implementation / remaining boundary |
|---|---|---|
| Secret Center `SYS/SECRET` | DONE (unit; PG IT needs Docker) | ADR-0028/0127; opaque handles; Key Ring by `keyVersion`; `secret.material.reencrypt` / `secret.key-ring.status`; process-local material SPI |
| Integration CONNECTOR + CONNECTION CRUD | DONE (code) | ADR-0026/0027/0029/0161/0164; Host store SPI ACTIVE-gated；`(owner, connectionId)` PK；Connection Gate list/get/mutate 按 CallerApp owner；错主/缺失同 not-found |
| Integration `http.rest` invoke | DONE (unit) | ADR-0034/0128; Gate invoke; Secret credential JSON; outbound SSRF DNS/IP guard; streamed 65_536 body cap; redirects NEVER |
| Integration outbound failure taxonomy | DONE (unit) | ADR-0152; `failureKind` on non-2xx Sync; `http.rest[KIND]` transport errors; no auto-retry |
| Integration inbound webhook accept | DONE (unit) | ADR-0107/0151/0164; Gate `webhook.accept|get|list-accepted`; `(owner, eventId)` PK；ACCEPTED ledger; duplicate soft ACK |
| Integration webhook HMAC verify | DONE (unit) | ADR-0108/0151; optional `webhookHmacSecret`; optional `timestampEpochSeconds` ±300s; fail closed before ledger insert |
| Integration webhook LOCAL completion | DONE (unit) | ADR-0116; ACTIVE-gated poll; ACCEPTED→COMPLETED noop; per-event FAILED; list limit hard-required |
| Integration webhook→Sync fan-out | DONE (unit) | ADR-0117; required eventId/payload/enqueueSync; atomic INBOUND Sync same id; no id mint |
| Integration Sync resource templates | DONE (unit) | ADR-0118/0119/0123; method/path/headers/query catalog; required list limit |
| Integration Sync OUTBOUND execute | DONE (unit) | ADR-0119; Gate sync.execute; LOCAL runner INBOUND-only; HTTP evidence on job |
| Integration Sync field mapping | DONE (unit) | ADR-0120; mapping catalog; OUTBOUND execute requires mapping; copy/const/coalesce |
| Integration Sync INBOUND mapping | DONE (unit) | ADR-0121; LOCAL runner requires mapping; apply response rules; finishInboundSyncMapped |
| Integration Sync accept catalog guards | DONE (unit) | ADR-0122; sync.accept + webhook fan-out require mapping; OUTBOUND also requires template |
| Integration CONNECTION delete ACCEPTED guard | DONE (unit) | ADR-0124; soft-disable blocked while ACCEPTED webhook/Sync remain |
| Integration ledger explicit fail | DONE (unit) | ADR-0125; Gate webhook.fail + sync.fail ACCEPTED→FAILED |
| Integration catalog delete ACCEPTED guard | DONE (unit) | ADR-0126; mapping/resource delete blocked while ACCEPTED Sync for resourceType |
| Integration http.rest foundation | DONE (unit) | ADR-0026…0126; see INTEGRATION_THIRD_PARTY_FLOW.md; OUTBOUND auto-runner/retries/other connectors post-foundation |
| Integration extensible connector catalog | DONE | ADR-0160; shared SPI; first-party Host ACTIVE register (`http.rest`/`s3.compatible`); third-party start/stop hot register after grant; Connection optional `configJson`; CI #51094781412 |
| Integration Sync accept ledger | DONE (unit) | ADR-0114/0164; `fw_plugin_integration_sync_job`；`(owner, jobId)` PK；required jobId/direction/resourceType/request + required list limit |
| Integration Sync LOCAL completion | DONE (unit) | ADR-0115/0121; ACTIVE-gated poll; INBOUND mapping apply → COMPLETED; per-job FAILED |
| Integration Host install covers Sync accept | DONE (code) | IntegrationCenterHostInstallPostgresTest accepts sync after connection create; Docker PG smoke required locally |
| Event Center durable outbox | DONE (unit + local PG install smoke) | ADR-0035/0129; controlled type catalog (`fw_plugin_event_type` + `event.type.register`); envelope columns; outbox retry/backoff; process-local delivery runner |
| Event outbox dead-letter replay | DONE (unit) | ADR-0146; Gate `event.outbox.list-failed` / `event.outbox.replay`; FAILED→PENDING |
| Event claim-before-invoke delivery | DONE (unit) | ADR-0129; `(eventId,subscriptionId)` unique; CLAIMED→DELIVERED/FAILED; ALREADY_DELIVERED skips side effects; at-least-once |
| Scheduler jobs + runner | DONE (unit + local PG install smoke) | ADR-0036/0043/0076/0131; job CRUD + update; process-local cron runner |
| Scheduler job update | DONE (unit) | ADR-0076; Gate `scheduler.job.update`; revision-guarded; preserves last-run history |
| Scheduler → Event fire publish | DONE (unit) | ADR-0043; optional `fireEventTypeId`; Host ACTIVE-gated outbox append; no plugin JAR dep |
| Scheduler real fire + recovery | DONE (unit) | ADR-0131/0147; Event/Gate target; claim lease; run history; timezone + misfire; fire timeout; failure backoff; consecutive-fail DISABLED; cancel=`disable` |
| Organization Directory | DONE (unit + local PG install smoke) | ADR-0032/0044/0045/0073/0074; units (+ central facilities) + member/DataScope + optional Node bind + parent CONTAINS materialize |
| Organization central facility kinds | DONE (unit) | ADR-0073; `CENTRAL_WAREHOUSE`/`CENTRAL_KITCHEN`; hierarchy + CHECK + Gate enum |
| Organization parent CONTAINS materialize | DONE (unit) | ADR-0074/0106; bind-node auto-materialize when both Nodes ready; explicit Gate for repair; clear/disable revoke mirror |
| Payment Account + scope USES | DONE (unit + local PG install smoke) | ADR-0038/0165; `(owner, accountId)` PK；CallerApp Gate；opaque scopeRefs resolve; exclusive SPI |
| File & Storage upload | PARTIAL (unit + local PG install smoke) | ADR-0039/0041/0139/0160/0161/0164; put/presign/PENDING/disable-purge; trusted CallerApp（非请求体 ownerAppCode）; `(owner, providerId)` PK + per-APP LOCAL default lazy ensure; Connection owner match; `s3.compatible` + connection-lookup; **no live S3/MinIO acceptance** |
| Storage APP tenancy + CallerApp | PARTIAL (unit + Host PG) | ADR-0161/0162/0164; `(owner, objectId|providerId)` PK；`storage_key`∈`apps/<owner>/`；provider/secret/connection 错主/缺失同 not-found；Provider 变更 ownership-first；缺 live S3 / 存量 `appCode` |
| Storage lifecycle PENDING + purge | PARTIAL (unit) | ADR-0139; PENDING reservation; confirm key match; LOCAL purge; expired meta Runner; S3 delete needs creds |
| Event bus Kafka/Redpanda produce | PARTIAL (producer-only) | ADR-0040/0129; `framework.event.bus.mode=noop\|kafka`; **explicitly producer-only** — no consumer group/offset/ack/rebalance; process-local fan-out remains the subscription path |
| Business SPI ACTIVE registration | DONE (unit) | Exclusive Host store SPIs register only while owning plugin ACTIVE |
| Event/Scheduler/Storage Host install Postgres smoke | DONE (local PG) | EventCenter/Scheduler/Storage HostInstallPostgresTest mirror org/payment |
| Event subscriptions / consumer fan-out | DONE (unit + local PG install smoke) | ADR-0042/0083; exact-type subscription CRUD + update; delivery ledger; runner fan-out |
| Event subscription update | DONE (unit) | ADR-0083; Gate `event.subscription.update`; displayName + consumerRef; eventTypeId immutable |
| Event consumerRef schemes | DONE (unit) | ADR-0068; `noop:`/`log:` → DELIVERED; `gate:` fail-closed until ADR-0070 |
| Event `gate:` Gate invoke | DONE (unit) | ADR-0070; Host Client Credentials → SERVICE token → `GateDispatcher`; per-sub FAILED keeps outbox DELIVERED |
| Messaging Host install Postgres smoke | DONE (local PG) | MessagingHostInstallPostgresTest; channel create + message send accept |
| Workflow Host install Postgres smoke | DONE (local PG) | WorkflowHostInstallPostgresTest; definition create + instance start |
| Search Host install Postgres smoke | DONE (local PG) | SearchHostInstallPostgresTest; index create + query accept |
| Reporting Host install Postgres smoke | DONE (local PG) | ReportingHostInstallPostgresTest; report create + export accept |
| AI Host install Postgres smoke | DONE (local PG) | AiHostInstallPostgresTest; model create + invocation accept |
| Org member + DataScope | DONE (unit) | ADR-0044/0150; member bind/list/disable; SELF_UNIT\|UNIT_SUBTREE\|UNIT_LIST; resolve + list-allowed-units Gate |
| Org DataScope → Reporting export | PARTIAL (unit) | ADR-0140; export.accept with params.unitId calls resolveAllowed |
| Org DataScope → Search query | PARTIAL (unit) | ADR-0142/0153; query.accept resolveAllowed + hit-level body.unitId filter |
| Cross-plugin acceptance matrix | PARTIAL (docs) | ADR-0141/0143–0145; Workflow MESSAGE + Reporting persistStorage PARTIAL; AI Tool OUT OF V1; Payment/Device sandbox BLOCKED |
| Reporting export → Storage put | PARTIAL (unit) | ADR-0144/0154; persistStorage put + optional downloadPresignSeconds |
| Workflow MESSAGE → Messaging | PARTIAL (unit) | ADR-0145; MESSAGE node appendAccepted; Messaging ACTIVE required |
| Payment channel config layer | CONFIG-READY | ADR-0143; modes/account/Gate/notify harden; sandbox e2e still BLOCKED |
| Per-unit Framework Node bind | DONE (unit) | ADR-0045; optional `framework_node_id` bind/clear; no auto Node provision |
| Payment account Node bind + USES node projection | DONE (unit) | ADR-0051; `bind-node`/`reify-scope`; UUID scopeRef; use-row source/target node ids |
| `fw_node_relation` payment USES reify | DONE (unit) | ADR-0057/0104; reify/bind-with-source auto-materialize; explicit `materialize-relation` for repair; UNIT USES→ACCOUNT rules at install |
| Payment USES unbind revokes Core relation | DONE (unit) | ADR-0058; unbind-scope revokes platform mirror idempotently; relation_id kept as audit pointer |
| Plugin USES materialize protocol | DONE (docs) | ADR-0104; SoT/trigger/idempotent/revoke/install boundaries for all plugins |
| Payment account / order / refund APP scope | DONE (unit + Host PG) | ADR-0165; `(owner, accountId|orderId|refundId)` PK；Gate CallerApp；错主≡缺失；跨 APP 同名 create OK |
| Payment order accept ledger | DONE (unit) | ADR-0064/0165; `payment.order.accept\|get`; `(owner, orderId)`；ACCEPTED durable |
| Payment refund accept ledger | DONE (unit) | ADR-0065/0165; `payment.refund.accept\|get`; `(owner, refundId)`；ACCEPTED durable |
| Payment order LOCAL completion | DONE (unit) | ADR-0066/0072; ACTIVE-gated; channel adapter → COMPLETED + `channel_trade_id`; per-order FAILED |
| Payment refund LOCAL completion | DONE (unit) | ADR-0067/0072; ACTIVE-gated; channel adapter → COMPLETED + `channel_refund_id`; per-refund FAILED |
| Payment LOCAL channel evidence | DONE (unit) | ADR-0072; `PaymentChannelAdapter` default `local_*` ids; Gate get exposes evidence |
| Payment notify-driven completion | DONE (unit) | ADR-0086; `mode=notify` 停 runner；Gate `payment.order|refund.notify-complete` |
| Payment unified channel execution | PARTIAL (unit) | ADR-0087/0138; `mode=channel` prepay + ingest-notify；金额核对+幂等；**sandbox e2e BLOCKED** |
| Payment Alipay channel adapter | PARTIAL (unit) | ADR-0088/0138; RSA2 验签 + amount；**no live sandbox** |
| Payment notify amount + idempotency | PARTIAL (unit) | ADR-0138; total_fee/total_amount 核对；COMPLETED 同 tradeId 软 ACK；**no refund signed ingest** |
| Payment channel refund execute | DONE (unit) | ADR-0089; Gate `payment.refund.execute`；微信 secapi mTLS / 支付宝 `trade.refund` |
| Payment channel QR prepay | DONE (unit) | ADR-0092; `payMode=QR` → 微信 NATIVE `codeUrl` / 支付宝 `trade.precreate` `qrCode` |
| Payment channel charge-code | DONE (unit) | ADR-0093; Gate `payment.order.charge-code`；微信 micropay / 支付宝 trade.pay；pending 保持 ACCEPTED |
| Payment channel order sync | DONE (unit) | ADR-0094; Gate `payment.order.sync-channel`；微信 orderquery / 支付宝 trade.query；一次 reconcile |
| Payment channel order close | DONE (unit) | ADR-0095; Gate `payment.order.close-channel`；微信 closeorder / 支付宝 trade.close → FAILED |
| Payment channel order cancel | DONE (unit) | ADR-0096; Gate `payment.order.cancel-channel`；微信 reverse（secapi）/ 支付宝 trade.cancel → FAILED |
| Payment channel H5/APP prepay | DONE (unit) | ADR-0097; `payMode=H5|APP` → 微信 MWEB/APP / 支付宝 wap.pay/app.pay |
| Payment channel refund sync | DONE (unit) | ADR-0098; Gate `payment.refund.sync-channel`；微信 refundquery / 支付宝 refund.query |
| Payment channel bill download | DONE (unit) | ADR-0099; Gate `payment.account.download-bill`；微信 downloadbill CSV / 支付宝 bill.downloadurl.query |
| Payment channel fund-flow download | DONE (unit) | ADR-0100; Gate `payment.account.download-fund-flow`；微信 downloadfundflow / 支付宝 signcustomer |
| Device registry catalog + scope USES | DONE (unit) | ADR-0101/0166; `(owner, deviceId)` PK；CallerApp Gate；opaque scopeRefs resolve |
| Device heartbeat / presence | DONE (unit) | ADR-0102/0166; Gate `device.heartbeat`；presence + lastSeenAt；不递增 revision |
| Device command accept ledger | DONE (unit) | ADR-0103/0156/0166; `(owner, commandId)`；Gate accept/list/complete/fail；Runner 按行 owner 收口 |
| Device local command transport | PARTIAL (unit) | ADR-0137; Runner + LocalDeviceTransport; `local:` externalRef ACK; non-local BLOCKED; **not** MQTT/vendor protocol |
| Device USES reify + Core relation mirror | DONE (unit) | ADR-0105/0104; `reify-scope` auto-materialize; `relation_id`; unbind revokes; UNIT USES→DEVICE rules at install |
| Payment Host install covers order/refund | DONE (local PG) | PaymentAccountHostInstallPostgresTest accepts order+refund after account bind |
| Messaging channel plugin | DONE (unit) | ADR-0046/0078/0166; `(owner, channelId)` PK；CallerApp Gate |
| Messaging channel update | DONE (unit) | ADR-0078/0166; Gate `messaging.channel.update`; displayName only; kind immutable |
| Messaging send accept ledger | DONE (unit) | ADR-0052/0166; `(owner, messageId)`；`messaging.message.send\|get`; ACCEPTED durable |
| Device / Messaging APP ID scope | DONE (unit) | ADR-0166; Flyway V125；错主≡缺失；Host runner 全局 poll + 行 owner；Workflow MESSAGE id-only 唯一 ACTIVE |
| Core AppScope + relation isolation | PARTIAL (unit) | ADR-0167; Gate 绑定 AppScope；Messaging/Storage/Device/Payment/Integration/Reporting/Workflow/Search/AI/Scheduler Host+Plugin 已迁（Flyway V126；插件用 AppScope）；Event/Organization 共享模式待明示 |
| Messaging LOCAL delivery runner | SUPERSEDED | ADR-0059 noop replaced by ADR-0132 Provider path |
| Messaging Provider send + receipts | PARTIAL (unit) | ADR-0132/0149; IN_APP DELIVERED; EMAIL/SMS/PUSH BLOCKED; recipient scheme; Gate list-failed/replay; **no** SMTP/SMS/Push adapters/templates |
| Workflow definition plugin | DONE (unit) | ADR-0047/0079; DEFINITION CRUD + update first-slice |
| Workflow definition update | DONE (unit) | ADR-0079; Gate `workflow.definition.update`; displayName only |
| Workflow start accept ledger | DONE (unit) | ADR-0053; `workflow.instance.start\|get`; ACCEPTED durable |
| Workflow LOCAL completion runner | SUPERSEDED | ADR-0060 noop replaced by ADR-0133 engine |
| Workflow minimal execution engine | PARTIAL (unit) | ADR-0133/0148; START/END/PASS/HUMAN/XOR/MESSAGE; reject/cancel/human-timeout; **no** parallel/suspend/reject-edge/retry |
| Search index plugin | DONE (unit) | ADR-0048/0080; INDEX CRUD + update first-slice |
| Search index update | DONE (unit) | ADR-0080; Gate `search.index.update`; displayName only |
| Search query accept ledger | PARTIAL (unit) | ADR-0054/0142/0153; accept/get + DataScope + hit unitId filter |
| Search LOCAL completion runner | SUPERSEDED | ADR-0061 noop replaced by ADR-0134 local index |
| Search local document index + query hits | PARTIAL (unit) | ADR-0134; document upsert/list; substring executor; result_json hits; **not** ES/OpenSearch |
| Reporting report plugin | DONE (unit) | ADR-0049/0081/0163; REPORT CRUD + CallerApp owner；`(owner, reportId)` PK |
| Reporting report update | DONE (unit) | ADR-0081/0163; Gate `reporting.report.update`；ownership-first |
| Reporting export accept ledger | PARTIAL (unit) | ADR-0055/0140/0154/0163; accept/get/cancel + `(owner, exportId)` PK；optional DataScope when params.unitId set |
| Reporting LOCAL completion runner | SUPERSEDED | ADR-0062 noop replaced by ADR-0135 local export |
| Reporting local export artifact | PARTIAL (unit) | ADR-0135; CSV/JSON artifact_json with contentBase64; **not** BI/Storage dump |
| AI model plugin | DONE (unit) | ADR-0050/0082; MODEL CRUD + update first-slice |
| AI model update | DONE (unit) | ADR-0082; Gate `ai.model.update`; displayName + providerRef |
| AI invoke accept ledger | DONE (unit) | ADR-0056; `ai.invocation.accept\|get`; ACCEPTED durable |
| AI LOCAL completion runner | SUPERSEDED | ADR-0063 noop replaced by ADR-0136 local provider |
| AI local provider output | PARTIAL (unit) | ADR-0136/0155; `local:` echo; cancel Gate; prompt 4k bound + log redact; non-local BLOCKED |
