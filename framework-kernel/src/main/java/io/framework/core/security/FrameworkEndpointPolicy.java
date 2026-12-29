package io.framework.core.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Set;

/**
 * 统一约束 Framework 对外安全端点。生产默认只接受 HTTPS；测试环境只有显式开启后，
 * 才接受 loopback 或 RFC1918 IPv4 字面地址上的 HTTP，避免各入口形成不同的放宽规则。
 */
@Component
public final class FrameworkEndpointPolicy {
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "[::1]");
    private static final String HTTP_SCHEME = "http";
    private static final String HTTPS_SCHEME = "https";
    private static final String ROOT_PATH = "/";

    private final boolean allowPrivateHttp;

    public FrameworkEndpointPolicy(
        @Value("${framework.auth.allow-private-http:false}") boolean allowPrivateHttp
    ) {
        this.allowPrivateHttp = allowPrivateHttp;
    }

    /** OAuth discovery 地址不允许凭据、查询参数或片段。 */
    public String canonicalMetadataUri(String value, String label) {
        if (value == null || value.isBlank()) return "";
        URI uri = parseAbsoluteUri(value, label);
        if (uri.getQuery() != null || uri.getFragment() != null || !isTransportAllowed(uri)) {
            throw invalid(label);
        }
        String normalized = uri.normalize().toString();
        while (normalized.endsWith(ROOT_PATH)) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    /** OAuth client resource 必须符合与 discovery 相同的传输安全边界。 */
    public void requireResourceUri(String value) {
        URI uri = parseAbsoluteUri(value, "OAuth resource");
        if (uri.getQuery() != null || uri.getFragment() != null || !isTransportAllowed(uri)) {
            throw invalid("OAuth resource");
        }
    }

    /** CORS Origin 必须是精确 origin，不允许路径、通配符或 URL 附加部分。 */
    public void requireOrigin(String value) {
        URI uri = parseAbsoluteUri(value, "Framework CORS origin");
        String path = uri.getRawPath();
        if (!isTransportAllowed(uri)
            || (path != null && !path.isEmpty() && !ROOT_PATH.equals(path))
            || uri.getQuery() != null || uri.getFragment() != null || value.contains("*")) {
            throw invalid("Framework CORS origin");
        }
    }

    private URI parseAbsoluteUri(String value, String label) {
        URI uri;
        try {
            uri = URI.create(value == null ? "" : value.trim());
        } catch (IllegalArgumentException exception) {
            throw invalid(label, exception);
        }
        if (!uri.isAbsolute() || uri.getHost() == null || uri.getUserInfo() != null) {
            throw invalid(label);
        }
        return uri;
    }

    private boolean isTransportAllowed(URI uri) {
        if (HTTPS_SCHEME.equalsIgnoreCase(uri.getScheme())) return true;
        if (!HTTP_SCHEME.equalsIgnoreCase(uri.getScheme())) return false;
        String host = uri.getHost();
        return LOOPBACK_HOSTS.contains(host) || (allowPrivateHttp && isRfc1918Ipv4(host));
    }

    private boolean isRfc1918Ipv4(String host) {
        if (host == null || !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return false;
        String[] parts = host.split("\\.");
        int[] octets = new int[parts.length];
        for (int index = 0; index < parts.length; index++) {
            octets[index] = Integer.parseInt(parts[index]);
            if (octets[index] > 255) return false;
        }
        return octets[0] == 10
            || (octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31)
            || (octets[0] == 192 && octets[1] == 168);
    }

    private IllegalArgumentException invalid(String label) {
        return new IllegalArgumentException(label
            + " must use HTTPS; HTTP is limited to loopback or explicitly enabled RFC1918 test addresses");
    }

    private IllegalArgumentException invalid(String label, Exception cause) {
        return new IllegalArgumentException(label
            + " must use HTTPS; HTTP is limited to loopback or explicitly enabled RFC1918 test addresses", cause);
    }
}
