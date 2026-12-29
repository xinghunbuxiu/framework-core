import { isIP } from 'node:net';

const LOOPBACK = new Set(['localhost', '127.0.0.1', '[::1]']);

/** 显式限制企业 HTTP 到字面私网地址，不通过 DNS 猜测可信网络。 */
export function requireEndpoint(value, allowPrivateHttp) {
  const url = new URL(value);
  const privateIpv4 = isIP(url.hostname) === 4 && (() => {
    const [first, second] = url.hostname.split('.').map(Number);
    return first === 10 || (first === 172 && second >= 16 && second <= 31)
      || (first === 192 && second === 168);
  })();
  if (url.username || url.password || url.search || url.hash
      || (url.protocol !== 'https:' && !(allowPrivateHttp && url.protocol === 'http:'
        && (privateIpv4 || LOOPBACK.has(url.hostname))))) {
    throw new Error('Endpoint requires HTTPS or explicitly enabled literal private HTTP.');
  }
  return url;
}

/** 固定 issuer origin；发现内容不能把 token、code 或 client 发往其他服务。 */
export function requireIssuerEndpoint(value, issuer, allowPrivateHttp) {
  const url = requireEndpoint(value, allowPrivateHttp);
  if (url.origin !== issuer.origin) throw new Error('OAuth endpoint origin differs from the configured issuer.');
  return url;
}
