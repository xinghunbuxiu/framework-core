import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { createOAuthSession } from './oauth-session.mjs';
import { requireEndpoint } from './endpoint-policy.mjs';

const args = process.argv.slice(2);
const option = (key) => args[args.indexOf(key) + 1];
const allowPrivateHttp = args.includes('--allow-private-http');
if (!args.includes('--url') || !args.includes('--issuer'))
  throw new Error('Usage: jtyd-framework-oauth-mcp --url URL --issuer URL [--allow-private-http] [--login]');
const resource = requireEndpoint(option('--url'), allowPrivateHttp);
const session = createOAuthSession({ resource: resource.href, issuer: option('--issuer'), allowPrivateHttp });

try {
  const token = await session.accessToken({ reauthorize: args.includes('--reauthorize') });
  if (args.includes('--headers')) {
    // 该模式只供本机 transport 子进程读取 stdout；父进程不得把 headers 打印进日志。
    process.stdout.write(JSON.stringify({ Authorization: `Bearer ${token}` }));
  } else if (args.includes('--login')) {
    console.error('Framework OAuth 登录成功，凭据保存在当前用户的独立连接目录。');
  } else {
    const executable = fileURLToPath(import.meta.url);
    const helperArgs = [process.execPath, executable, '--url', resource.href, '--issuer', option('--issuer'),
      ...(allowPrivateHttp ? ['--allow-private-http'] : []), '--headers'];
    // 标准双协议 transport 处理 2025/2026 MCP 转换；不复制 Gate、业务逻辑或工具定义。
    // OAuth 由上面的标准会话提供，不让 transport 再启动一套登录。
    const transportArgs = [fileURLToPath(new URL('./jtyd-framework-http-proxy.mjs', import.meta.url)),
      resource.href, '--transport', 'http-only', '--protocol', 'auto', '--no-oauth',
      '--silent',
      '--header-command', helperArgs.map(shellQuote).join(' '),
      ...(allowPrivateHttp ? ['--allow-http'] : [])];
    const child = spawn(process.execPath, transportArgs, { stdio: 'inherit' });
    for (const signal of ['SIGINT', 'SIGTERM']) process.once(signal, () => child.kill(signal));
    child.once('error', fail);
    child.once('exit', (code) => { process.exitCode = code ?? 1; });
  }
} catch (error) {
  fail(error);
}

function shellQuote(value) {
  if (process.platform === 'win32') throw new Error('This enterprise OAuth agent currently supports macOS and Linux.');
  return `'${value.replace(/'/gu, `'\\''`)}'`;
}

function fail(error) {
  // 不输出完整响应体、HTTP headers 或 token，错误状态与协议错误码已足够定位。
  console.error(`Framework MCP 连接失败：${error.code ?? error.name ?? 'Error'} ${error.message}`);
  process.exitCode = 1;
}
