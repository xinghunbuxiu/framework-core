import { build } from 'esbuild';
import { mkdir, copyFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

const root = new URL('../', import.meta.url);
const banner = 'import { createRequire as nodeCreateRequire } from "node:module"; const require = nodeCreateRequire(import.meta.url);';
await mkdir(new URL('dist/', root), { recursive: true });
for (const [entry, output] of [
  ['src/cli.mjs', 'jtyd-framework-oauth-mcp.mjs'],
  ['node_modules/mcp-remote/dist/proxy.js', 'jtyd-framework-http-proxy.mjs'],
]) {
  await build({ entryPoints: [fileURLToPath(new URL(entry, root))],
    outfile: fileURLToPath(new URL(`dist/${output}`, root)), bundle: true,
    platform: 'node', format: 'esm', banner: { js: banner }, logLevel: 'info' });
}
for (const [source, destination] of [
  ['node_modules/mcp-remote/LICENSE', 'mcp-remote.LICENSE'],
  ['node_modules/openid-client/LICENSE.md', 'openid-client.LICENSE'],
]) await copyFile(new URL(source, root), new URL(`dist/${destination}`, root));
