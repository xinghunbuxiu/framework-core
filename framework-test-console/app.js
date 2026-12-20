"use strict";

const MCP_PROTOCOL_VERSION = "2026-07-28";
const state = { actions: [], tools: [], rpcId: 0 };

const byId = (id) => document.getElementById(id);
const serviceToken = () => bearer(byId("serviceToken").value);
const humanToken = () => bearer(byId("humanToken").value);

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
    const select = byId("restAction");
    select.replaceChildren(new Option("选择一个 Gate Action", ""));
    for (const action of state.actions) select.add(new Option(action.action, action.action));
    select.dispatchEvent(new Event("change"));
    setStatus("Gate Catalog 已加载：" + state.actions.length + " 个 Action", true);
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
  const token = requireServiceToken();
  const human = requireHumanToken();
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
  headers["X-Human-Authorization"] = human;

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
    return;
  }
  const requirements = [];
  if (action.requiresService) requirements.push("SERVICE");
  if (action.requiresHuman) requirements.push("HUMAN");
  byId("restRequirements").textContent = "需要身份：" + (requirements.join(" + ") || "无");
  if (action.inputSchema) show("restInput", action.inputSchema);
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
  byId("humanToken").value = "";
  byId("humanRefreshToken").value = "";
  byId("humanPassword").value = "";
  byId("serviceClientSecret").value = "";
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
byId("invokeRest").addEventListener("click", invokeRest);
byId("discoverMcp").addEventListener("click", discoverMcp);
byId("listTools").addEventListener("click", listTools);
byId("callTool").addEventListener("click", callTool);
byId("clearTokens").addEventListener("click", () => {
  lockConsole("凭据已清空，请重新登录。");
});
byId("clearLog").addEventListener("click", () => { byId("requestLog").textContent = "尚无请求。"; });

lockConsole();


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
