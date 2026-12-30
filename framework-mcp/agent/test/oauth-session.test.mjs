import test from 'node:test';
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { createHash } from 'node:crypto';
import { mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { createOAuthSession } from '../src/oauth-session.mjs';
import { requireEndpoint, requireIssuerEndpoint } from '../src/endpoint-policy.mjs';

test('private HTTP requires opt-in and cannot redirect OAuth to another origin', () => {
  assert.throws(() => requireEndpoint('http://192.168.32.151:18089/mcp', false));
  assert.equal(requireEndpoint('http://192.168.32.151:18089/mcp', true).hostname, '192.168.32.151');
  for (const value of ['http://example.com/mcp', 'http://169.254.169.254/mcp',
    'http://user@192.168.1.1/mcp', 'https://example.com/mcp?token=secret'])
    assert.throws(() => requireEndpoint(value, true));
  assert.throws(() => requireIssuerEndpoint('https://other.example/token', new URL('https://auth.example'), false));
});

async function fixture(t, { wrongState = false, changedIssuer = false, loseRefreshResponse = false } = {}) {
  const credentialRoot = await mkdtemp(path.join(tmpdir(), 'jtyd-oauth-test-'));
  const facts = { registrations: 0, exchanges: 0, refreshes: 0, requests: [] };
  let issuer;
  const server = createServer(async (request, response) => {
    let body = '';
    for await (const chunk of request) body += chunk;
    facts.requests.push(request.url);
    response.setHeader('Content-Type', 'application/json');
    if (request.url === '/.well-known/oauth-authorization-server') {
      response.end(JSON.stringify({ issuer: changedIssuer ? 'https://different.example' : issuer,
        authorization_endpoint: `${issuer}/authorize`, token_endpoint: `${issuer}/token`,
        registration_endpoint: `${issuer}/register`, response_types_supported: ['code'],
        code_challenge_methods_supported: ['S256'], token_endpoint_auth_methods_supported: ['none'] }));
    } else if (request.url === '/register') {
      facts.registrations++;
      facts.registration = JSON.parse(body);
      assert.equal(facts.registration.token_endpoint_auth_method, 'none');
      response.writeHead(201).end(JSON.stringify({ ...facts.registration, client_id: 'test-public-client' }));
    } else if (request.url === '/token') {
      const params = new URLSearchParams(body);
      assert.equal(params.get('resource'), `${issuer}/mcp`);
      assert.equal(params.get('client_id'), 'test-public-client');
      if (params.get('grant_type') === 'authorization_code') {
        facts.exchanges++;
        assert.ok(params.get('code_verifier'));
        assert.equal(params.get('code'), 'test-one-time-code');
      } else {
        facts.refreshes++;
        assert.equal(params.get('grant_type'), 'refresh_token');
        assert.equal(params.get('refresh_token'), 'test-refresh-token');
        if (loseRefreshResponse) { response.destroy(); return; }
      }
      response.end(JSON.stringify({ token_type: 'Bearer', access_token: `test-access-${facts.exchanges + facts.refreshes}`,
        expires_in: 300, refresh_token: 'test-refresh-token', scope: 'mcp:tools', resource: `${issuer}/mcp` }));
    } else response.writeHead(404).end('{}');
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  issuer = `http://127.0.0.1:${server.address().port}`;
  let time = Date.now();
  const options = { resource: `${issuer}/mcp`, issuer, allowPrivateHttp: true, credentialRoot,
    clock: () => time, log: () => {}, timeoutMs: 5000,
    openBrowser: async (value) => {
      const url = new URL(value);
      assert.equal(url.searchParams.get('code_challenge_method'), 'S256');
      assert.equal(url.searchParams.get('resource'), `${issuer}/mcp`);
      const callback = new URL(url.searchParams.get('redirect_uri'));
      callback.searchParams.set('code', 'test-one-time-code');
      callback.searchParams.set('state', wrongState ? 'incorrect-state' : url.searchParams.get('state'));
      await fetch(callback);
    } };
  t.after(async () => { server.closeAllConnections(); await new Promise((resolve) => server.close(resolve));
    await rm(credentialRoot, { recursive: true, force: true }); });
  return { options, facts, advance: () => { time += 301_000; } };
}

test('DCR and PKCE login persist private credentials; concurrent sessions rotate refresh once', async (t) => {
  const { options, facts, advance } = await fixture(t);
  const first = createOAuthSession(options);
  assert.equal(await first.accessToken(), 'test-access-1');
  const stored = JSON.parse(await readFile(first.storeFile, 'utf8'));
  assert.equal(stored.issuer, options.issuer);
  assert.equal((await stat(first.storeFile)).mode & 0o777, 0o600);
  assert.equal((await stat(path.dirname(first.storeFile))).mode & 0o777, 0o700);
  assert.equal(facts.registrations, 1);
  assert.equal(facts.exchanges, 1);
  advance();
  const second = createOAuthSession(options);
  assert.deepEqual(await Promise.all([first.accessToken(), second.accessToken()]), ['test-access-2', 'test-access-2']);
  assert.equal(facts.refreshes, 1);
});

test('callback with wrong state never exchanges a code or saves credentials', async (t) => {
  const { options, facts } = await fixture(t, { wrongState: true });
  const session = createOAuthSession(options);
  await assert.rejects(session.accessToken(), (error) => /unexpected "state"/u.test(error.cause?.message));
  assert.equal(facts.exchanges, 0);
  await assert.rejects(readFile(session.storeFile), { code: 'ENOENT' });
});

test('mismatched issuer stops before client registration', async (t) => {
  const { options, facts } = await fixture(t, { changedIssuer: true });
  await assert.rejects(createOAuthSession(options).accessToken(), /issuer metadata/iu);
  assert.equal(facts.registrations, 0);
});

test('explicit reauthorization performs a fresh public login rather than reusing saved authority', async (t) => {
  const { options, facts } = await fixture(t);
  const session = createOAuthSession(options);
  await session.accessToken();
  await session.accessToken({ reauthorize: true });
  assert.equal(facts.registrations, 2);
  assert.equal(facts.exchanges, 2);
  assert.equal(facts.refreshes, 0);
});

test('a consumed refresh with lost response cannot be replayed by a new session', async (t) => {
  const {options,facts,advance}=await fixture(t,{loseRefreshResponse:true});
  const session=createOAuthSession(options);
  await session.accessToken();advance();
  await assert.rejects(session.accessToken(),{code:'FRAMEWORK_OAUTH_REAUTHORIZATION_REQUIRED'});
  assert.equal(facts.refreshes,1);
  const pendingFile=path.join(path.dirname(session.storeFile),'refresh-pending.json');
  const pending=await readFile(pendingFile,'utf8');
  assert.equal(pending.includes('test-refresh-token'),false);
  assert.equal((await stat(pendingFile)).mode & 0o777,0o600);
  await assert.rejects(createOAuthSession(options).accessToken(),{code:'FRAMEWORK_OAUTH_REAUTHORIZATION_REQUIRED'});
  assert.equal(facts.refreshes,1,'recovery must not send the consumed token again');
  await session.accessToken({reauthorize:true});
  assert.equal(facts.exchanges,2);
  await assert.rejects(readFile(pendingFile),{code:'ENOENT'});
});

test('a leftover marker is removed only when a distinct replacement credential was saved',async(t)=>{
  const {options,facts}=await fixture(t);const session=createOAuthSession(options);
  await session.accessToken();
  const pendingFile=path.join(path.dirname(session.storeFile),'refresh-pending.json');
  const marker={version:1,resource:options.resource,issuer:options.issuer,
    refreshIdentity:createHash('sha256').update('previous-consumed-refresh').digest('hex')};
  await writeFile(pendingFile,JSON.stringify(marker),{mode:0o600});
  assert.equal(await createOAuthSession(options).accessToken(),'test-access-1');
  assert.equal(facts.refreshes,0);
  await assert.rejects(readFile(pendingFile),{code:'ENOENT'});
  await writeFile(pendingFile,JSON.stringify({...marker,refreshIdentity:undefined}),{mode:0o600});
  await assert.rejects(createOAuthSession(options).accessToken(),{code:'FRAMEWORK_OAUTH_REAUTHORIZATION_REQUIRED'});
  assert.equal(facts.refreshes,0);
});
