"use strict";

const MCP_PROTOCOL_VERSION = "2026-07-28";
const MCP_OAUTH_SCOPE = "mcp:tools";
const MCP_OAUTH_PENDING_KEY = "framework.mcp.oauth.pending";
const SUBMIT_PACK_ACTION = "auth.app-action-request.submit-pack";
const LIST_PENDING_ACTION = "auth.app-action-request.list-pending";
const REVIEW_BATCH_ACTION = "auth.app-action-request.review-batch";
const state = { actions: [], packs: [], pendingRequests: [], tools: [], rpcId: 0, mcpOAuth: null };

const byId = (id) => document.getElementById(id);
const serviceToken = () => bearer(byId("serviceToken").value);
const humanToken = () => bearer(byId("humanToken").value);
const mcpOAuthToken = () => bearer(byId("mcpOAuthToken").value);

function bearer(value) {
  const token = String(value || "").trim();
  if (!token) return "";
  return token.startsWith("Bearer ") ? token : "Bearer " + token;
}

function secureUrl(value, label) {
  const url = new URL(String(value || "").trim());
  const local = ["localhost", "127.0.0.1"].includes(url.hostname);
  if (url.protocol !== "https:" && !(local && url.protocol === "http:"))
    throw new Error(label + " 必须使用 HTTPS（本机 localhost 测试除外）");
  if (url.username || url.password || url.search || url.hash)
    throw new Error(label + " 不允许包含用户名、密码、查询参数或片段");
  return url;
}

function coreUrl(path) {
  const url = secureUrl(byId("coreBase").value, "Framework URL");
  url.pathname = url.pathname.replace(/\/+$/, "") + path;
  return url.toString();
}

function mcpUrl() {
  const url = secureUrl(byId("mcpEndpoint").value, "MCP Endpoint");
  if (!url.pathname.endsWith("/mcp")) throw new Error("MCP Endpoint 必须以 /mcp 结尾");
  return url.toString();
}

function correlationId() {
  if (!crypto.randomUUID) throw new Error("当前浏览器不支持 crypto.randomUUID，请使用现代 HTTPS 浏览器");
  return crypto.randomUUID();
}

async function readBody(response) {
  const text = await response.text();
  if (!text) return null;
  const contentType = response.headers.get("content-type") || "";
  if (contentType.includes("text/event-stream")) {
    const data = text.split(/\r?\n/)
      .filter((line) => line.startsWith("data:"))
      .map((line) => line.slice(5).trim())
      .filter(Boolean);
    if (!data.length) return text;
    return JSON.parse(data[data.length - 1]);
  }
  if (contentType.includes("json")) {
    try { return JSON.parse(text); } catch { return text; }
  }
  return text;
}

function show(elementId, value) {
  byId(elementId).textContent = typeof value === "string" ? value : JSON.stringify(value, null, 2);
}

function logEntry(method, target, status, correlation) {
  const line = new Date().toISOString() + "  " + method + "  " + target
    + "  HTTP " + status + "  correlation=" + correlation;
  const current = byId("requestLog").textContent;
  byId("requestLog").textContent = current === "尚无请求。" ? line : line + "\n" + current;
}

function setStatus(message, ok = false) {
  byId("pageStatus").textContent = message;
  byId("pageStatus").style.color = ok ? "#17613d" : "#42516b";
  const sidebarStatus = byId("sidebarStatus");
  if (sidebarStatus) sidebarStatus.textContent = message;
}

function requireTestEnvironment() {
  if (!byId("testEnvironmentConfirmed").checked)
    throw new Error("请先确认目标地址属于专用测试/验收环境；测试台不会默认对生产环境发起调用。");
}

function requireHumanToken() {
  const token = humanToken();
  if (!token) throw new Error("请先使用 HUMAN 账号登录");
  return token;
}

function requireServiceToken() {
  const token = serviceToken();
  if (!token) throw new Error("请先填写 SERVICE Bearer Token");
  return token;
}

function requireMcpOAuthToken() {
  const token = mcpOAuthToken();
  if (!token) throw new Error("请先点击「授权 MCP」完成 OAuth，或粘贴有效的 MCP OAuth Access Token");
  return token;
}

function mcpRedirectUri() {
  if (window.location.origin === "https://framework-test-console.pages.dev")
    return "https://framework-test-console.pages.dev/";
  const url = new URL(window.location.href);
  url.search = "";
  url.hash = "";
  let href = url.toString();
  if (!href.endsWith("/")) href += "/";
  return href;
}

function mcpResourceUri() {
  return mcpUrl();
}

function base64Url(bytes) {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

async function createPkce() {
  const verifierBytes = crypto.getRandomValues(new Uint8Array(32));
  const verifier = base64Url(verifierBytes);
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier));
  return { verifier, challenge: base64Url(new Uint8Array(digest)) };
}

function clearOAuthQuery() {
  const url = new URL(window.location.href);
  if (!url.searchParams.has("code") && !url.searchParams.has("error") && !url.searchParams.has("state"))
    return;
  url.search = "";
  window.history.replaceState({}, document.title, url.pathname + url.hash);
}

async function exchangeMcpAuthorizationCode(code, pending) {
  requireTestEnvironment();
  const correlation = correlationId();
  const body = new URLSearchParams({
    grant_type: "authorization_code",
    client_id: pending.clientId,
    code,
    redirect_uri: pending.redirectUri,
    code_verifier: pending.verifier,
    resource: pending.resource
  });
  const response = await fetch(coreUrl("/oauth/token"), {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded",
      "Accept": "application/json",
      "X-Correlation-ID": correlation
    },
    body,
    credentials: "omit",
    cache: "no-store"
  });
  const result = await readBody(response);
  logEntry("POST", "/oauth/token · authorization_code", response.status, correlation);
  if (!response.ok) throw new Error("OAuth token 交换失败 HTTP " + response.status + ": " + JSON.stringify(result));
  if (!result || !result.access_token) throw new Error("OAuth token 响应缺少 access_token");
  byId("mcpOAuthToken").value = result.access_token;
  state.mcpOAuth = {
    refreshToken: result.refresh_token || "",
    scope: result.scope || MCP_OAUTH_SCOPE,
    resource: result.resource || pending.resource,
    expiresIn: result.expires_in
  };
  return result;
}

async function authorizeMcp() {
  try {
    requireTestEnvironment();
    const clientId = byId("oauthClientId").value.trim();
    if (!clientId) throw new Error("请填写 OAuth Client ID");
    const redirectUri = mcpRedirectUri();
    const resource = mcpResourceUri();
    const { verifier, challenge } = await createPkce();
    const oauthState = crypto.randomUUID();
    const pending = { clientId, redirectUri, resource, verifier, state: oauthState, coreBase: byId("coreBase").value.trim() };
    sessionStorage.setItem(MCP_OAUTH_PENDING_KEY, JSON.stringify(pending));
    state.mcpOAuthPending = pending;

    const authorize = new URL(coreUrl("/oauth/authorize"));
    authorize.searchParams.set("response_type", "code");
    authorize.searchParams.set("client_id", clientId);
    authorize.searchParams.set("redirect_uri", redirectUri);
    authorize.searchParams.set("resource", resource);
    authorize.searchParams.set("scope", MCP_OAUTH_SCOPE);
    authorize.searchParams.set("code_challenge", challenge);
    authorize.searchParams.set("code_challenge_method", "S256");
    authorize.searchParams.set("state", oauthState);

    // Same-window redirect keeps PKCE verifier in this tab's sessionStorage.
    // Popups lose opener/sessionStorage across the Core→Pages hop and often miss token exchange.
    setStatus("正在跳转 Core 授权…", true);
    show("mcpOutput", {
      message: "即将跳转到 Core 登录/同意页。完成后会自动回到本页并写入 MCP OAuth Access Token。",
      redirectUri,
      resource
    });
    window.location.assign(authorize.toString());
  } catch (error) {
    show("mcpOutput", error.message);
    setStatus("MCP OAuth 授权启动失败");
  }
}

async function completeMcpOAuthFromRedirect() {
  const params = new URLSearchParams(window.location.search);
  const code = params.get("code");
  const error = params.get("error");
  const returnedState = params.get("state");
  if (!code && !error) return false;

  const pendingRaw = sessionStorage.getItem(MCP_OAUTH_PENDING_KEY);
  const pending = pendingRaw ? JSON.parse(pendingRaw) : state.mcpOAuthPending;
  clearOAuthQuery();

  if (window.opener && !window.opener.closed) {
    window.opener.postMessage({
      type: "framework.mcp.oauth.callback",
      code,
      error,
      state: returnedState,
      errorDescription: params.get("error_description")
    }, window.location.origin);
    window.close();
    return true;
  }

  if (error) {
    sessionStorage.removeItem(MCP_OAUTH_PENDING_KEY);
    const detail = params.get("error_description") ? (" · " + params.get("error_description")) : "";
    if (error === "already_processed") {
      show("mcpOutput", "授权请求已处理过（可能重复点击了同意）。若下方还没有 MCP Token，请再点一次「授权 MCP」。" + detail);
      setStatus("请重新授权 MCP");
    } else {
      show("mcpOutput", "MCP OAuth 被拒绝：" + error + detail);
      setStatus("MCP OAuth 授权失败");
    }
    return true;
  }
  if (!pending || !pending.verifier) {
    show("mcpOutput", "缺少 PKCE 状态，请重新点击「授权 MCP」。");
    setStatus("MCP OAuth 状态丢失");
    return true;
  }
  if (pending.state !== returnedState) {
    sessionStorage.removeItem(MCP_OAUTH_PENDING_KEY);
    show("mcpOutput", "OAuth state 不匹配，已中止。");
    setStatus("MCP OAuth state 校验失败");
    return true;
  }
  if (pending.coreBase) {
    byId("coreBase").value = pending.coreBase;
    byId("loginCoreBase").value = pending.coreBase;
  }
  byId("testEnvironmentConfirmed").checked = true;
  byId("loginTestConfirmed").checked = true;
  try {
    await exchangeMcpAuthorizationCode(code, pending);
    sessionStorage.removeItem(MCP_OAUTH_PENDING_KEY);
    show("mcpOutput", {
      message: "MCP OAuth 授权成功，Access Token 已填入连接配置。",
      scope: state.mcpOAuth && state.mcpOAuth.scope,
      resource: state.mcpOAuth && state.mcpOAuth.resource,
      expiresIn: state.mcpOAuth && state.mcpOAuth.expiresIn
    });
    setStatus("MCP OAuth 授权成功", true);
  } catch (exchangeError) {
    sessionStorage.removeItem(MCP_OAUTH_PENDING_KEY);
    show("mcpOutput", exchangeError.message);
    setStatus("MCP OAuth token 交换失败");
  }
  return true;
}

window.addEventListener("message", async (event) => {
  if (event.origin !== window.location.origin) return;
  const data = event.data;
  if (!data || data.type !== "framework.mcp.oauth.callback") return;
  const pendingRaw = sessionStorage.getItem(MCP_OAUTH_PENDING_KEY);
  const pending = pendingRaw ? JSON.parse(pendingRaw) : state.mcpOAuthPending;
  if (data.error) {
    sessionStorage.removeItem(MCP_OAUTH_PENDING_KEY);
    if (data.error === "already_processed") {
      show("mcpOutput", "授权请求已处理过。若还没有 MCP Token，请再点一次「授权 MCP」。");
      setStatus("请重新授权 MCP");
    } else {
      show("mcpOutput", "MCP OAuth 被拒绝：" + data.error + (data.errorDescription ? (" · " + data.errorDescription) : ""));
      setStatus("MCP OAuth 授权失败");
    }
    return;
  }
  if (!pending || !pending.verifier) {
    show("mcpOutput", "缺少 PKCE 状态，请重新点击「授权 MCP」。");
    setStatus("MCP OAuth 状态丢失");
    return;
  }
  if (pending.state !== data.state) {
    sessionStorage.removeItem(MCP_OAUTH_PENDING_KEY);
    show("mcpOutput", "OAuth state 不匹配，已中止。");
    setStatus("MCP OAuth state 校验失败");
    return;
  }
  try {
    byId("testEnvironmentConfirmed").checked = true;
    await exchangeMcpAuthorizationCode(data.code, pending);
    sessionStorage.removeItem(MCP_OAUTH_PENDING_KEY);
    show("mcpOutput", {
      message: "MCP OAuth 授权成功，Access Token 已填入连接配置。",
      scope: state.mcpOAuth && state.mcpOAuth.scope,
      resource: state.mcpOAuth && state.mcpOAuth.resource,
      expiresIn: state.mcpOAuth && state.mcpOAuth.expiresIn
    });
    setStatus("MCP OAuth 授权成功", true);
  } catch (exchangeError) {
    sessionStorage.removeItem(MCP_OAUTH_PENDING_KEY);
    show("mcpOutput", exchangeError.message);
    setStatus("MCP OAuth token 交换失败");
  }
});

function selectedPack() {
  const packId = byId("packSelect").value;
  if (!packId) return null;
  return state.packs.find((pack) => pack.id === packId) || null;
}

function renderPackTable() {
  const body = byId("packTableBody");
  body.replaceChildren();
  if (!state.packs.length) {
    const row = document.createElement("tr");
    const cell = document.createElement("td");
    cell.colSpan = 4;
    cell.textContent = "Catalog 未返回 packs。";
    row.appendChild(cell);
    body.appendChild(row);
    return;
  }
  for (const pack of state.packs) {
    const row = document.createElement("tr");
    const id = document.createElement("td");
    id.innerHTML = "<code></code>";
    id.querySelector("code").textContent = pack.id;
    const status = document.createElement("td");
    status.className = pack.complete ? "pack-complete" : "pack-incomplete";
    status.textContent = pack.complete ? "complete" : "incomplete";
    const caps = document.createElement("td");
    caps.textContent = Array.isArray(pack.capabilities) ? pack.capabilities.join(", ") : "";
    const actions = document.createElement("td");
    if (pack.complete) {
      actions.textContent = String((pack.actions || []).length);
    } else {
      const missing = Array.isArray(pack.missingCapabilities) ? pack.missingCapabilities.join(", ") : "";
      actions.textContent = "missing: " + missing;
    }
    row.append(id, status, caps, actions);
    body.appendChild(row);
  }
}

function renderPackSelect() {
  const select = byId("packSelect");
  const previous = select.value;
  select.replaceChildren(new Option("全部 Actions（不筛选）", ""));
  for (const pack of state.packs) {
    const label = pack.id + (pack.complete ? " · complete" : " · incomplete");
    select.add(new Option(label, pack.id));
  }
  if ([...select.options].some((option) => option.value === previous))
    select.value = previous;
  updatePackControls();
}

function visibleActions() {
  const pack = selectedPack();
  if (!pack) return state.actions;
  if (!pack.complete) return [];
  const allowed = new Set(pack.actions || []);
  return state.actions.filter((action) => allowed.has(action.action));
}

function renderActionSelect() {
  const select = byId("restAction");
  const previous = select.value;
  const actions = visibleActions();
  select.replaceChildren(new Option(actions.length ? "选择一个 Gate Action" : "当前 Pack 无可用 Action", ""));
  for (const action of actions) {
    const capability = action.capability || "?";
    select.add(new Option(capability + " · " + action.action, action.action));
  }
  if ([...select.options].some((option) => option.value === previous))
    select.value = previous;
  select.dispatchEvent(new Event("change"));
}

function updatePackControls() {
  const pack = selectedPack();
  const submit = byId("submitPack");
  if (!pack) {
    byId("packStatus").textContent = "未筛选 Pack；可浏览全部 Actions。submit-pack 需要先选择完整 Pack。";
    submit.disabled = true;
    return;
  }
  if (!pack.complete) {
    const missing = Array.isArray(pack.missingCapabilities) ? pack.missingCapabilities.join(", ") : "";
    byId("packStatus").textContent = pack.id + " 不完整，缺少：" + missing + "。不能 submit-pack。";
    submit.disabled = true;
    return;
  }
  byId("packStatus").textContent = pack.id + " 完整，含 "
    + (pack.actions || []).length + " 个 catalog actions。填写 Manifest version 后可 submit-pack。";
  submit.disabled = false;
}

async function loadCatalog() {
  try {
    requireTestEnvironment();
    requireHumanToken();
    const token = requireServiceToken();
    const human = requireHumanToken();
    const url = coreUrl("/gate/catalog");
    const response = await fetch(url, {
      method: "GET",
      headers: { "Authorization": token, "X-Human-Authorization": human, "Accept": "application/json" },
      credentials: "omit",
      cache: "no-store"
    });
    const body = await readBody(response);
    if (!response.ok) throw new Error("Gate Catalog HTTP " + response.status + ": " + JSON.stringify(body));
    if (!body || body.schemaVersion !== 2 || !Array.isArray(body.actions) || !Array.isArray(body.packs))
      throw new Error("Gate Catalog schemaVersion 或 actions/packs 不符合当前契约 (需要 schemaVersion=2)");

    state.actions = body.actions;
    state.packs = body.packs;
    renderPackTable();
    renderPackSelect();
    renderActionSelect();
    setStatus("Gate Catalog 已加载：" + state.actions.length + " 个 Action / "
      + state.packs.length + " 个 Pack", true);
    logEntry("GET", "/gate/catalog", response.status, "—");
    show("restOutput", body);
  } catch (error) {
    setStatus("连接失败");
    show("restOutput", error.message);
  }
}

function selectedAction() {
  return state.actions.find((action) => action.action === byId("restAction").value);
}

async function submitPack() {
  try {
    requireTestEnvironment();
    const pack = selectedPack();
    if (!pack) throw new Error("请先选择 Pack");
    if (!pack.complete) throw new Error("不能对不完整 Pack 执行 submit-pack");
    const manifestVersion = byId("packManifestVersion").value.trim();
    if (!manifestVersion) throw new Error("必须显式填写 Manifest version（控制台不会默认填写）");
    const correlation = correlationId();
    const headers = {
      "Authorization": requireServiceToken(),
      "X-Human-Authorization": requireHumanToken(),
      "Content-Type": "application/json",
      "Accept": "application/json",
      "X-Correlation-ID": correlation
    };
    const response = await fetch(coreUrl("/gate/invoke"), {
      method: "POST",
      headers,
      body: JSON.stringify({
        action: SUBMIT_PACK_ACTION,
        input: { packId: pack.id, manifestVersion }
      }),
      credentials: "omit",
      cache: "no-store"
    });
    const body = await readBody(response);
    logEntry("POST", "/gate/invoke · " + SUBMIT_PACK_ACTION, response.status, correlation);
    show("restOutput", body);
    if (!response.ok) throw new Error("submit-pack HTTP " + response.status + ": " + JSON.stringify(body));
    setStatus("submit-pack 已提交：" + pack.id, true);
  } catch (error) {
    show("restOutput", error.message);
    setStatus("submit-pack 失败");
  }
}

function renderPendingTable(items) {
  const body = byId("pendingTableBody");
  body.replaceChildren();
  state.pendingRequests = Array.isArray(items) ? items : [];
  if (!state.pendingRequests.length) {
    const row = document.createElement("tr");
    const cell = document.createElement("td");
    cell.colSpan = 4;
    cell.textContent = "没有 pending 请求。";
    row.appendChild(cell);
    body.appendChild(row);
    return;
  }
  for (const item of state.pendingRequests) {
    const row = document.createElement("tr");
    const check = document.createElement("td");
    const input = document.createElement("input");
    input.type = "checkbox";
    input.className = "pending-check";
    input.value = item.id;
    input.checked = true;
    check.appendChild(input);
    const id = document.createElement("td");
    id.innerHTML = "<code></code>";
    id.querySelector("code").textContent = item.id;
    const action = document.createElement("td");
    action.textContent = item.attributes && item.attributes.actionId ? item.attributes.actionId : "";
    const effective = document.createElement("td");
    effective.textContent = item.effective ? "yes" : "no";
    row.append(check, id, action, effective);
    body.appendChild(row);
  }
}

async function listPending() {
  try {
    requireTestEnvironment();
    const appNodeId = byId("pendingAppNodeId").value.trim();
    if (!appNodeId) throw new Error("必须显式填写 App Node ID");
    const correlation = correlationId();
    const response = await fetch(coreUrl("/gate/invoke"), {
      method: "POST",
      headers: {
        "X-Human-Authorization": requireHumanToken(),
        "Content-Type": "application/json",
        "Accept": "application/json",
        "X-Correlation-ID": correlation
      },
      body: JSON.stringify({
        action: LIST_PENDING_ACTION,
        input: { appNodeId, page: 0, size: 100 }
      }),
      credentials: "omit",
      cache: "no-store"
    });
    const body = await readBody(response);
    logEntry("POST", "/gate/invoke · " + LIST_PENDING_ACTION, response.status, correlation);
    show("restOutput", body);
    if (!response.ok) throw new Error("list-pending HTTP " + response.status + ": " + JSON.stringify(body));
    renderPendingTable(body.items || []);
    setStatus("list-pending：" + (body.items ? body.items.length : 0) + " / total=" + body.total, true);
  } catch (error) {
    show("restOutput", error.message);
    setStatus("list-pending 失败");
  }
}

async function reviewBatch() {
  try {
    requireTestEnvironment();
    const decision = byId("reviewBatchDecision").value;
    if (!decision) throw new Error("必须显式选择 Decision");
    const ids = [...document.querySelectorAll(".pending-check:checked")].map((el) => el.value);
    if (!ids.length) throw new Error("请至少勾选一个 pending request");
    const reason = byId("reviewBatchReason").value.trim();
    const input = { requestRelationIds: ids, decision };
    if (reason) input.reason = reason;
    const correlation = correlationId();
    const response = await fetch(coreUrl("/gate/invoke"), {
      method: "POST",
      headers: {
        "X-Human-Authorization": requireHumanToken(),
        "Content-Type": "application/json",
        "Accept": "application/json",
        "X-Correlation-ID": correlation
      },
      body: JSON.stringify({ action: REVIEW_BATCH_ACTION, input }),
      credentials: "omit",
      cache: "no-store"
    });
    const body = await readBody(response);
    logEntry("POST", "/gate/invoke · " + REVIEW_BATCH_ACTION, response.status, correlation);
    show("restOutput", body);
    if (!response.ok) throw new Error("review-batch HTTP " + response.status + ": " + JSON.stringify(body));
    setStatus("review-batch 完成：" + ids.length + " 条", true);
    await listPending();
  } catch (error) {
    show("restOutput", error.message);
    setStatus("review-batch 失败");
  }
}

async function invokeRest() {
  try {
    requireTestEnvironment();
    const action = selectedAction();
    if (!action) throw new Error("请先读取 Catalog 并选择 Action");
    const input = JSON.parse(byId("restInput").value);
    const correlation = correlationId();
    const headers = {
      "Content-Type": "application/json",
      "Accept": "application/json",
      "X-Correlation-ID": correlation
    };
    headers["X-Human-Authorization"] = requireHumanToken();
    if (action.requiresService) headers.Authorization = requireServiceToken();
    const response = await fetch(coreUrl("/gate/invoke"), {
      method: "POST",
      headers,
      body: JSON.stringify({ action: action.action, input }),
      credentials: "omit",
      cache: "no-store"
    });
    const body = await readBody(response);
    logEntry("POST", "/gate/invoke · " + action.action, response.status, correlation);
    show("restOutput", body);
    setStatus(response.ok ? "Gate 调用完成" : "Gate 调用被拒绝", response.ok);
  } catch (error) {
    show("restOutput", error.message);
  }
}

async function mcpRequest(method, params = {}, name = null) {
  requireTestEnvironment();
  const token = requireMcpOAuthToken();
  const correlation = correlationId();
  const meta = {
    "io.modelcontextprotocol/protocolVersion": MCP_PROTOCOL_VERSION,
    "io.modelcontextprotocol/clientCapabilities": {},
    "io.modelcontextprotocol/clientInfo": {
      name: "framework-test-console",
      version: "0.1.0"
    }
  };
  const request = {
    jsonrpc: "2.0",
    id: ++state.rpcId,
    method,
    params: { ...params, _meta: meta }
  };
  const headers = {
    "Authorization": token,
    "Content-Type": "application/json",
    "Accept": "application/json, text/event-stream",
    "MCP-Protocol-Version": MCP_PROTOCOL_VERSION,
    "Mcp-Method": method,
    "X-Correlation-ID": correlation
  };
  if (name) headers["Mcp-Name"] = name;

  const response = await fetch(mcpUrl(), {
    method: "POST",
    headers,
    body: JSON.stringify(request),
    credentials: "omit",
    cache: "no-store"
  });
  const body = await readBody(response);
  logEntry("POST", "/mcp · " + method + (name ? " · " + name : ""), response.status, correlation);
  if (!response.ok) throw new Error("MCP HTTP " + response.status + ": " + JSON.stringify(body));
  if (body && body.error) throw new Error("MCP JSON-RPC error: " + JSON.stringify(body.error));
  return body;
}

async function discoverMcp() {
  try {
    const result = await mcpRequest("server/discover");
    show("mcpOutput", result);
    setStatus("MCP server/discover 成功", true);
  } catch (error) {
    show("mcpOutput", error.message);
    setStatus("MCP 连接失败");
  }
}

async function listTools() {
  try {
    const response = await mcpRequest("tools/list");
    const tools = response && response.result && response.result.tools;
    if (!Array.isArray(tools)) throw new Error("MCP tools/list 未返回 result.tools");
    state.tools = tools;
    const select = byId("mcpTool");
    select.replaceChildren(new Option("选择一个 MCP Tool", ""));
    for (const tool of tools) select.add(new Option(tool.name, tool.name));
    select.dispatchEvent(new Event("change"));
    show("mcpOutput", response);
    setStatus("MCP tools/list 成功：" + tools.length + " 个 Tool", true);
  } catch (error) {
    show("mcpOutput", error.message);
    setStatus("MCP tools/list 失败");
  }
}

async function callTool() {
  try {
    const name = byId("mcpTool").value;
    if (!name) throw new Error("请先执行 tools/list 并选择 Tool");
    const args = JSON.parse(byId("mcpInput").value);
    const response = await mcpRequest("tools/call", { name, arguments: args }, name);
    show("mcpOutput", response);
    const isError = Boolean(response && response.result && response.result.isError);
    setStatus(isError ? "MCP Tool 返回业务错误" : "MCP tools/call 完成", !isError);
  } catch (error) {
    show("mcpOutput", error.message);
    setStatus("MCP Tool 调用失败");
  }
}

byId("restAction").addEventListener("change", () => {
  const action = selectedAction();
  if (!action) {
    byId("restRequirements").textContent = "尚未选择 Action。";
    byId("restSchema").textContent = "尚未加载 Action Schema。";
    return;
  }
  const requirements = [];
  if (action.requiresService) requirements.push("SERVICE");
  if (action.requiresHuman) requirements.push("HUMAN");
  const capability = action.capability ? ("capability=" + action.capability + " · ") : "";
  byId("restRequirements").textContent = capability + "需要身份：" + (requirements.join(" + ") || "无");
  show("restSchema", {
    action: action.action,
    capability: action.capability,
    nodeType: action.nodeType,
    inputSchema: action.inputSchema,
    outputSchema: action.outputSchema
  });
  if (action.inputSchema) byId("restInput").value = JSON.stringify(action.inputSchema, null, 2);
});

byId("packSelect").addEventListener("change", () => {
  updatePackControls();
  renderActionSelect();
});

byId("mcpTool").addEventListener("change", () => {
  const tool = state.tools.find((candidate) => candidate.name === byId("mcpTool").value);
  show("mcpSchema", tool ? tool.inputSchema : "尚未加载工具定义。");
  byId("mcpInput").value = "{}";
});


async function loginFromGate() {
  const button = byId("loginSubmit");
  const message = byId("loginMessage");
  try {
    const core = byId("loginCoreBase").value.trim();
    const identifier = byId("loginIdentifier").value.trim();
    const password = byId("loginPassword").value;
    if (!core || !identifier || !password) throw new Error("请填写 Core 地址、账号和密码。");
    if (!byId("loginTestConfirmed").checked) throw new Error("请先确认这是专用测试/验收环境。");
    secureUrl(core, "Framework URL");
    byId("coreBase").value = core;
    byId("testEnvironmentConfirmed").checked = true;
    button.disabled = true;
    message.textContent = "正在验证账号…";
    const result = await authPost("/auth/human/login", { identifier, password });
    if (!result || !result.accessToken) throw new Error("登录响应缺少 Access Token。");
    byId("humanToken").value = result.accessToken;
    byId("humanRefreshToken").value = result.refreshToken || "";
    byId("humanIdentifier").value = identifier;
    byId("humanPassword").value = "";
    byId("loginPassword").value = "";
    byId("loginGate").hidden = true;
    document.querySelector(".workspace").hidden = false;
    message.textContent = "登录成功。";
    showAuthResult("HUMAN 登录成功。", {
      tokenType: result.tokenType, expiresIn: result.expiresIn, sessionId: result.sessionId
    });
    setStatus("已登录", true);
    await loadApps();
  } catch (error) {
    byId("loginPassword").value = "";
    message.textContent = "登录失败：" + error.message;
    setStatus("登录失败");
  } finally {
    button.disabled = false;
  }
}

function lockConsole(message = "请登录后继续。") {
  byId("serviceToken").value = "";
  byId("mcpOAuthToken").value = "";
  byId("humanToken").value = "";
  byId("humanRefreshToken").value = "";
  byId("humanPassword").value = "";
  byId("serviceClientSecret").value = "";
  state.mcpOAuth = null;
  byId("testEnvironmentConfirmed").checked = false;
  document.querySelector(".workspace").hidden = true;
  byId("loginGate").hidden = false;
  byId("loginPassword").value = "";
  byId("loginMessage").textContent = message;
  setStatus("未登录");
}

async function authPost(path, payload, authorization = "") {
  requireTestEnvironment();
  const correlation = correlationId();
  const headers = { "Content-Type": "application/json", "Accept": "application/json",
    "X-Correlation-ID": correlation };
  if (authorization) headers.Authorization = authorization;
  const response = await fetch(coreUrl(path), {
    method: "POST", headers, body: payload === null ? undefined : JSON.stringify(payload),
    credentials: "omit", cache: "no-store"
  });
  const body = await readBody(response);
  logEntry("POST", path, response.status, correlation);
  if (!response.ok) throw new Error("HTTP " + response.status + ": " + JSON.stringify(body));
  return body;
}

function showAuthResult(message, details = {}) {
  show("authOutput", { message, ...details });
}

async function humanLogin() {
  try {
    const identifier = byId("humanIdentifier").value.trim();
    const password = byId("humanPassword").value;
    if (!identifier || !password) throw new Error("请输入 HUMAN 账号标识和密码");
    const result = await authPost("/auth/human/login", { identifier, password });
    byId("humanToken").value = result.accessToken || "";
    byId("humanRefreshToken").value = result.refreshToken || "";
    byId("humanPassword").value = "";
    showAuthResult("HUMAN 登录成功，Access Token 已放入连接配置。", {
      tokenType: result.tokenType, expiresIn: result.expiresIn,
      sessionId: result.sessionId
    });
    setStatus("HUMAN 登录成功", true);
  } catch (error) {
    byId("humanPassword").value = "";
    showAuthResult("HUMAN 登录失败：" + error.message);
    setStatus("HUMAN 登录失败");
  }
}

async function humanRefresh() {
  try {
    const refreshToken = byId("humanRefreshToken").value.trim();
    if (!refreshToken) throw new Error("没有 Refresh Token，请先登录");
    const result = await authPost("/auth/human/refresh", { refreshToken });
    byId("humanToken").value = result.accessToken || "";
    byId("humanRefreshToken").value = result.refreshToken || "";
    showAuthResult("HUMAN Token 刷新成功；旧 Refresh Token 已轮换。", {
      tokenType: result.tokenType, expiresIn: result.expiresIn,
      sessionId: result.sessionId
    });
    setStatus("HUMAN Token 已刷新", true);
  } catch (error) {
    showAuthResult("HUMAN Token 刷新失败：" + error.message);
    setStatus("HUMAN Token 刷新失败");
  }
}

async function humanLogout() {
  try {
    const token = humanToken();
    if (!token) throw new Error("当前没有 HUMAN Access Token");
    await authPost("/auth/human/logout", null, token);
    lockConsole("已退出登录。");
    showAuthResult("HUMAN 会话已撤销，Access Token 与 Refresh Token 已清空。");
  } catch (error) {
    showAuthResult("HUMAN 退出失败：" + error.message);
    setStatus("HUMAN 退出失败");
  }
}


let lastAppRegistration = null;

async function invokeHumanGate(action, input) {
  requireTestEnvironment();
  const correlation = correlationId();
  const response = await fetch(coreUrl("/gate/invoke"), {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "Accept": "application/json",
      "X-Human-Authorization": requireHumanToken(),
      "X-Correlation-ID": correlation
    },
    body: JSON.stringify({ action, input }),
    credentials: "omit",
    cache: "no-store"
  });
  const body = await readBody(response);
  logEntry("POST", "/gate/invoke · " + action, response.status, correlation);
  if (!response.ok) throw new Error("HTTP " + response.status + ": " + JSON.stringify(body));
  return body;
}

async function registerApp() {
  const button = byId("appRegister");
  button.disabled = true;
  try {
    const result = await invokeHumanGate("core.app.register", {
      appName: byId("appName").value.trim(),
      instanceName: byId("appInstanceName").value.trim(),
      identityName: byId("appIdentityName").value.trim(),
      description: byId("appDescription").value.trim() || null
    });
    lastAppRegistration = result;
    byId("serviceInstanceNodeId").value = result.instanceNodeId || "";
    byId("serviceIdentityNodeId").value = result.identityNodeId || "";
    if (result.appNodeId) byId("pendingAppNodeId").value = result.appNodeId;
    byId("useRegisteredAppIds").disabled = !result.instanceNodeId || !result.identityNodeId;
    show("appRegistrationResult", {
      status: "REGISTERED",
      app: { name: result.appName, nodeId: result.appNodeId },
      instance: { name: result.instanceName, nodeId: result.instanceNodeId },
      serviceIdentity: { name: result.identityName, nodeId: result.identityNodeId },
      systemRelations: result.relationIds
    });
    setStatus("应用注册完成，三个 Node 与系统关系已创建", true);
    await loadApps();
  } catch (error) {
    lastAppRegistration = null;
    byId("useRegisteredAppIds").disabled = true;
    show("appRegistrationResult", "注册失败，事务未完成：\n" + error.message);
    setStatus("应用注册失败");
  } finally {
    button.disabled = false;
  }
}

async function loadApps() {
  try {
    const result = await invokeHumanGate("core.app.list", { page: 0, size: 50 });
    show("appListOutput", result);
  } catch (error) {
    show("appListOutput", "读取应用列表失败：" + error.message);
  }
}

async function loadDatabaseDiagnostics() {
  const button = byId("loadDatabaseDiagnostics");
  button.disabled = true;
  try {
    const result = await invokeHumanGate("core.database.diagnostics", {});
    show("databaseDiagnosticsOutput", result);
    const connection = result && result.connection;
    setStatus(connection && connection.connected
      ? "数据库连接正常，诊断数据已读取"
      : "数据库连接或诊断读取失败",
      Boolean(connection && connection.connected));
  } catch (error) {
    show("databaseDiagnosticsOutput", "数据库诊断读取失败：\\n" + error.message);
    setStatus("数据库诊断读取失败");
  } finally {
    button.disabled = false;
  }
}

async function createServiceCredential() {
  try {
    requireTestEnvironment();
    const token = humanToken();
    if (!token) throw new Error("请先使用平台管理员 HUMAN 账号登录");
    const instanceNodeId = byId("serviceInstanceNodeId").value.trim();
    const identityNodeId = byId("serviceIdentityNodeId").value.trim();
    if (!instanceNodeId || !identityNodeId) throw new Error("请输入 APP Instance 与 SERVICE Identity Node UUID");
    const correlation = correlationId();
    const response = await fetch(coreUrl("/gate/invoke"), {
      method: "POST",
      headers: {
        "Content-Type": "application/json", "Accept": "application/json",
        "X-Human-Authorization": token, "X-Correlation-ID": correlation
      },
      body: JSON.stringify({
        action: "auth.service-credential.create",
        input: { instanceNodeId, identityNodeId }
      }),
      credentials: "omit", cache: "no-store"
    });
    const result = await readBody(response);
    logEntry("POST", "/gate/invoke · auth.service-credential.create", response.status, correlation);
    if (!response.ok) throw new Error("HTTP " + response.status + ": " + JSON.stringify(result));
    byId("serviceClientId").value = result.clientId || "";
    byId("serviceClientSecret").value = result.clientSecret || "";
    showAuthResult("SERVICE 凭证已创建。Client Secret 仅返回本次，请立即妥善保管；可继续签发 Access Token。", {
      credentialId: result.id, clientId: result.clientId,
      status: result.status, expiresAt: result.expiresAt, revision: result.revision
    });
    setStatus("SERVICE 凭证创建成功", true);
  } catch (error) {
    showAuthResult("SERVICE 凭证创建失败：" + error.message);
    setStatus("SERVICE 凭证创建失败");
  }
}

async function serviceIssue() {
  try {
    const clientId = byId("serviceClientId").value.trim();
    const clientSecret = byId("serviceClientSecret").value;
    if (!clientId || !clientSecret) throw new Error("请输入 Client ID 和 Client Secret");
    const result = await authPost("/auth/service/token", { clientId, clientSecret });
    byId("serviceToken").value = result.accessToken || "";
    byId("serviceClientSecret").value = "";
    showAuthResult("SERVICE 凭证认证成功，Access Token 已签发并放入连接配置。", {
      tokenType: result.tokenType, expiresIn: result.expiresIn
    });
    setStatus("SERVICE Token 已签发", true);
  } catch (error) {
    byId("serviceClientSecret").value = "";
    showAuthResult("SERVICE Token 签发失败：" + error.message);
    setStatus("SERVICE Token 签发失败");
  }
}

byId("loginSubmit").addEventListener("click", loginFromGate);
byId("loginPassword").addEventListener("keydown", (event) => { if (event.key === "Enter") loginFromGate(); });
byId("humanLogin").addEventListener("click", humanLogin);
byId("humanRefresh").addEventListener("click", humanRefresh);
byId("humanLogout").addEventListener("click", humanLogout);
byId("serviceCredentialCreate").addEventListener("click", createServiceCredential);
byId("appRegister").addEventListener("click", registerApp);
byId("refreshApps").addEventListener("click", loadApps);
byId("loadDatabaseDiagnostics").addEventListener("click", loadDatabaseDiagnostics);
byId("useRegisteredAppIds").addEventListener("click", () => {
  if (!lastAppRegistration) return;
  document.querySelector("#credentials").scrollIntoView({ behavior: "smooth", block: "start" });
  createServiceCredential();
});
byId("serviceIssue").addEventListener("click", serviceIssue);
byId("loadCatalog").addEventListener("click", loadCatalog);
byId("submitPack").addEventListener("click", submitPack);
byId("listPending").addEventListener("click", listPending);
byId("reviewBatch").addEventListener("click", reviewBatch);
byId("invokeRest").addEventListener("click", invokeRest);
byId("authorizeMcp").addEventListener("click", authorizeMcp);
byId("discoverMcp").addEventListener("click", discoverMcp);
byId("listTools").addEventListener("click", listTools);
byId("callTool").addEventListener("click", callTool);
byId("clearTokens").addEventListener("click", () => {
  lockConsole("凭据已清空，请重新登录。");
});
byId("clearLog").addEventListener("click", () => { byId("requestLog").textContent = "尚无请求。"; });

(async () => {
  const handledOAuth = await completeMcpOAuthFromRedirect();
  if (handledOAuth && byId("mcpOAuthToken").value) {
    byId("loginGate").hidden = true;
    document.querySelector(".workspace").hidden = false;
    byId("testEnvironmentConfirmed").checked = true;
    setStatus("MCP OAuth 已就绪；请按需登录 HUMAN 使用 Gate。", true);
    return;
  }
  if (handledOAuth) {
    const detail = byId("pageStatus").textContent || "授权回调未完成";
    byId("loginGate").hidden = false;
    document.querySelector(".workspace").hidden = true;
    byId("loginMessage").textContent =
      "MCP 授权已返回，但未拿到 Access Token（" + detail + "）。请登录后到「服务连接」再点一次「授权 MCP」。";
    setStatus(detail);
    return;
  }
  lockConsole();
})();


// Fixed conversations behave like separate chat windows.
const conversationLinks = [...document.querySelectorAll(".side-nav a")];
const conversationTargets = conversationLinks
  .map((link) => document.querySelector(link.getAttribute("href")))
  .filter(Boolean);
const conversationTitles = {
  overview: "工作台总览",
  apps: "应用注册",
  credentials: "身份与凭证",
  rest: "Gate REST",
  mcp: "MCP 服务",
  logs: "请求审计",
  database: "数据库诊断"
};

function activateConversation(targetId) {
  const viewId = targetId === "overview" ? "overview" : targetId;
  document.querySelectorAll("[data-chat-view]").forEach((view) => {
    view.hidden = view.dataset.chatView !== viewId;
  });
  conversationLinks.forEach((link) => {
    const active = link.getAttribute("href") === "#" + targetId;
    link.classList.toggle("active", active);
    if (active) link.setAttribute("aria-current", "location");
    else link.removeAttribute("aria-current");
  });
  const title = byId("conversationTitle");
  if (title) title.textContent = conversationTitles[viewId] || "工作台";
}

conversationLinks.forEach((link) => {
  link.addEventListener("click", (event) => {
    event.preventDefault();
    const targetId = link.getAttribute("href").slice(1);
    activateConversation(targetId);
    window.history.replaceState(null, "", "#" + targetId);
    window.scrollTo({ top: 0, behavior: "smooth" });
  });
});

activateConversation(location.hash.slice(1) || "overview");
