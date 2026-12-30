import * as oauth from 'openid-client';
import { createHash, randomUUID } from 'node:crypto';
import { createServer } from 'node:http';
import { chmod, mkdir, open as openFile, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import path from 'node:path';
import open from 'open';
import { requireEndpoint, requireIssuerEndpoint } from './endpoint-policy.mjs';

const SCOPE = 'mcp:tools';
const STORE_VERSION = 1;
const CLOCK_SKEW_SECONDS = 30;
const REAUTHORIZATION_REQUIRED = 'FRAMEWORK_OAUTH_REAUTHORIZATION_REQUIRED';

/** 结果丢失时停止旧 refresh 的重复消费，不以再次请求探测其是否已被使用。 */
export class OAuthReauthorizationRequiredError extends Error {
  constructor(options) {
    super('Framework OAuth refresh result is uncertain or authorization was rejected; explicit reauthorization is required.', options);
    this.name = 'OAuthReauthorizationRequiredError';
    this.code = REAUTHORIZATION_REQUIRED;
  }
}

/**
 * 每个 endpoint 一套用户凭据；锁覆盖注册、浏览器授权及 refresh，多个会话不会覆盖 refresh 链。
 * 所有 OAuth 协议检查由 openid-client 执行，私网 HTTP 使用其正式 opt-in API。
 */
export function createOAuthSession({ resource, issuer, allowPrivateHttp = false,
  credentialRoot = path.join(homedir(), '.config', 'jtyd', 'framework-oauth'),
  openBrowser = open, timeoutMs = 300_000, clock = () => Date.now(), log = (message) => console.error(message) }) {
  const resourceUrl = requireEndpoint(resource, allowPrivateHttp);
  const issuerUrl = requireEndpoint(issuer, allowPrivateHttp);
  const issuerValue = issuerUrl.href.replace(/\/$/u, '');
  const key = createHash('sha256').update(JSON.stringify([resourceUrl.href, issuerValue])).digest('hex');
  const directory = path.join(credentialRoot, key);
  const storeFile = path.join(directory, 'session.json');
  const pendingRefreshFile = path.join(directory, 'refresh-pending.json');
  const lockDirectory = path.join(directory, 'lock');
  let inFlight;

  const issuerFetch = async (input, init) => {
    const target = typeof input === 'string' || input instanceof URL ? input : input.url;
    requireIssuerEndpoint(target, issuerUrl, allowPrivateHttp);
    return fetch(input, { ...init, redirect: 'error', signal: AbortSignal.timeout(20_000) });
  };
  const options = { [oauth.customFetch]: issuerFetch,
    execute: allowPrivateHttp ? [oauth.allowInsecureRequests] : [] };

  const configuration = (metadata, client) => {
    const config = new oauth.Configuration(metadata, client.client_id,
      { token_endpoint_auth_method: 'none' }, oauth.None());
    config[oauth.customFetch] = issuerFetch;
    if (allowPrivateHttp) oauth.allowInsecureRequests(config);
    return config;
  };

  const read = async () => {
    try {
      const stored = JSON.parse(await readFile(storeFile, 'utf8'));
      if (stored.version !== STORE_VERSION || stored.resource !== resourceUrl.href
        || stored.issuer !== issuerValue || !stored.client?.client_id)
        throw new Error('OAuth credential identity does not match this connection.');
      return stored;
    } catch (error) {
      if (error.code === 'ENOENT') return undefined;
      throw error;
    }
  };
  const save = async (stored) => {
    const temporary = path.join(directory, `session.${randomUUID()}.tmp`);
    try {
      const file = await openFile(temporary, 'wx', 0o600);
      try { await file.writeFile(JSON.stringify(stored)); await file.sync(); }
      finally { await file.close(); }
      await rename(temporary, storeFile);
      await chmod(storeFile, 0o600);
      const folder = await openFile(directory, 'r');
      try { await folder.sync(); } finally { await folder.close(); }
    } finally { await rm(temporary, { force: true }); }
  };
  const refreshIdentity = (token) => createHash('sha256').update(token).digest('hex');
  const reconcilePendingRefresh = async (stored) => {
    let pending;
    try { pending = JSON.parse(await readFile(pendingRefreshFile, 'utf8')); }
    catch (error) { if (error.code === 'ENOENT') return; throw error; }
    if (!pending || Object.keys(pending).sort().join() !== ['version','resource','issuer','refreshIdentity'].sort().join()
      || !/^[0-9a-f]{64}$/u.test(pending.refreshIdentity)
      || pending.version !== STORE_VERSION || pending.resource !== resourceUrl.href || pending.issuer !== issuerValue
      || !stored?.tokens?.refresh_token || pending.refreshIdentity === refreshIdentity(stored.tokens.refresh_token))
      throw new OAuthReauthorizationRequiredError();
    // 新会话已同步保存，但清理标记前进程中断；不再消费旧凭据即可安全清理。
    await rm(pendingRefreshFile);
  };
  const beginRefresh = async (token) => {
    const file = await openFile(pendingRefreshFile, 'wx', 0o600);
    try {
      await file.writeFile(JSON.stringify({ version: STORE_VERSION, resource: resourceUrl.href, issuer: issuerValue,
        refreshIdentity: refreshIdentity(token) }));
      await file.sync();
    } finally { await file.close(); }
    const folder = await openFile(directory, 'r');
    try { await folder.sync(); } finally { await folder.close(); }
  };
  const metadata = async () => {
    const discoveryUrl = new URL(`/.well-known/oauth-authorization-server${issuerUrl.pathname.replace(/\/$/u, '')}`, issuerUrl);
    const response = await issuerFetch(discoveryUrl);
    if (!response.ok) throw new Error(`OAuth discovery returned HTTP ${response.status}.`);
    const value = await response.json();
    if (value.issuer !== issuerValue) throw new Error('OAuth issuer metadata does not match the configured issuer.');
    for (const field of ['authorization_endpoint', 'token_endpoint', 'registration_endpoint'])
      requireIssuerEndpoint(value[field], issuerUrl, allowPrivateHttp);
    if (!value.code_challenge_methods_supported?.includes('S256')) throw new Error('OAuth requires PKCE S256.');
    return value;
  };

  const login = async (serverMetadata) => {
    let resolveCallback;
    let rejectCallback;
    const callback = new Promise((resolve, reject) => { resolveCallback = resolve; rejectCallback = reject; });
    // 超时可能发生于注册请求期间，立即挂接 handler，避免未处理的 Promise rejection。
    void callback.catch(() => {});
    // 回调只监听 loopback；其他路径不能终止或消费当前授权。
    const server = createServer((request, response) => {
      const url = new URL(request.url, redirectUri);
      if (request.method !== 'GET' || url.pathname !== '/oauth/callback') {
        response.writeHead(404).end();
        return;
      }
      response.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8',
        'Cache-Control': 'no-store', 'Content-Security-Policy': "default-src 'none'" });
      response.end('授权回调已收到，请返回开发工具查看结果。');
      resolveCallback(url);
    });
    await new Promise((resolve, reject) => {
      server.once('error', reject);
      server.listen(0, '127.0.0.1', resolve);
    });
    const redirectUri = `http://127.0.0.1:${server.address().port}/oauth/callback`;
    const timer = setTimeout(() => rejectCallback(new Error('OAuth browser authorization timed out.')), timeoutMs);
    try {
      const registered = await oauth.dynamicClientRegistration(issuerUrl, {
        client_name: 'JTYD Framework MCP', redirect_uris: [redirectUri],
        token_endpoint_auth_method: 'none', grant_types: ['authorization_code', 'refresh_token'],
        response_types: ['code'], scope: SCOPE,
      }, oauth.None(), { ...options, algorithm: 'oauth2' });
      const client = registered.clientMetadata();
      if (client.client_secret || client.token_endpoint_auth_method !== 'none')
        throw new Error('Dynamic registration must produce a public client without a secret.');
      const config = configuration(serverMetadata, client);
      const verifier = oauth.randomPKCECodeVerifier();
      const state = oauth.randomState();
      const authorizationUrl = oauth.buildAuthorizationUrl(config, {
        redirect_uri: redirectUri, scope: SCOPE, resource: resourceUrl.href,
        code_challenge: await oauth.calculatePKCECodeChallenge(verifier),
        code_challenge_method: 'S256', state,
      });
      log(`请在浏览器完成 Framework 授权：${authorizationUrl.href}`);
      await openBrowser(authorizationUrl.href);
      const tokens = await oauth.authorizationCodeGrant(config, await callback,
        { pkceCodeVerifier: verifier, expectedState: state }, { resource: resourceUrl.href });
      validateTokens(tokens);
      const stored = { version: STORE_VERSION, resource: resourceUrl.href, issuer: issuerValue,
        client, tokens: { ...tokens, expires_at: Math.floor(clock() / 1000) + tokens.expires_in } };
      await save(stored);
      await rm(pendingRefreshFile, { force: true });
      return stored.tokens.access_token;
    } finally {
      clearTimeout(timer);
      server.close();
      server.closeAllConnections();
    }
  };

  const acquire = async () => {
    await mkdir(directory, { recursive: true, mode: 0o700 });
    await chmod(directory, 0o700);
    const deadline = clock() + timeoutMs;
    while (true) {
      try {
        await mkdir(lockDirectory, { mode: 0o700 });
        await writeFile(path.join(lockDirectory, 'owner.json'), JSON.stringify({ pid: process.pid }), { mode: 0o600 });
        return;
      } catch (error) {
        if (error.code !== 'EEXIST') throw error;
        // 只回收能够证明确已退出的持锁进程；不能根据文件年龄猜测当前授权已经结束。
        try {
          const owner = JSON.parse(await readFile(path.join(lockDirectory, 'owner.json'), 'utf8'));
          if (Number.isSafeInteger(owner.pid) && owner.pid > 0) {
            try { process.kill(owner.pid, 0); }
            catch (probe) { if (probe.code === 'ESRCH') await rm(lockDirectory, { recursive: true }); }
          }
        } catch (probe) { if (probe.code !== 'ENOENT') throw probe; }
        if (clock() >= deadline) throw new Error('Another Framework OAuth operation still holds the endpoint lock.');
        await new Promise((resolve) => setTimeout(resolve, 250));
      }
    }
  };

  const resolveToken = async (reauthorize) => {
    await acquire();
    try {
      const stored = reauthorize ? undefined : await read();
      if (!reauthorize) await reconcilePendingRefresh(stored);
      if (stored?.tokens?.access_token && stored.tokens.expires_at > clock() / 1000 + CLOCK_SKEW_SECONDS)
        return stored.tokens.access_token;
      const serverMetadata = await metadata();
      if (stored?.tokens?.refresh_token) {
        await beginRefresh(stored.tokens.refresh_token);
        try {
          const tokens = await oauth.refreshTokenGrant(configuration(serverMetadata, stored.client),
            stored.tokens.refresh_token, { resource: resourceUrl.href });
          validateTokens(tokens);
          const next = { ...stored, tokens: { ...tokens,
            refresh_token: tokens.refresh_token ?? stored.tokens.refresh_token,
            expires_at: Math.floor(clock() / 1000) + tokens.expires_in } };
          await save(next);
          await rm(pendingRefreshFile);
          return next.tokens.access_token;
        } catch (cause) {
          // 包括响应丢失、被撤销和落盘失败；保留标记，阻止后续进程重复使用同一旧 refresh。
          throw new OAuthReauthorizationRequiredError({ cause });
        }
      }
      return await login(serverMetadata);
    } finally {
      await rm(lockDirectory, { recursive: true });
    }
  };

  function validateTokens(tokens) {
    if (!tokens.access_token || !Number.isFinite(tokens.expires_in) || tokens.expires_in <= 0
      || (tokens.resource !== undefined && tokens.resource !== resourceUrl.href)
      || (tokens.scope !== undefined && !tokens.scope.split(/\s+/u).includes(SCOPE)))
      throw new Error('OAuth token response does not grant the configured MCP resource.');
  }

  return Object.freeze({
    storeFile,
    accessToken({ reauthorize = false } = {}) {
      // 同一进程并发请求复用一次 refresh，跨进程再由 endpoint 锁串行。
      if (!inFlight) inFlight = resolveToken(reauthorize).finally(() => { inFlight = undefined; });
      return inFlight;
    },
  });
}
