package io.framework.mcp.config;

import java.net.URI;
import java.util.Set;

/** MCP 部署端点的单一安全策略。默认只允许 HTTPS；隔离测试环境显式开启后， HTTP 仍只允许 loopback 或 RFC1918 IPv4 字面地址。 */
final class McpEndpointPolicy {
    private static final Set<String> LOOPBACK_HOSTS =
            Set.of("localhost", "127.0.0.1", "::1", "[::1]");
    private static final String HTTP_SCHEME = "http";
    private static final String HTTPS_SCHEME = "https";
    private static final String MCP_PATH = "/mcp";
    private static final String ROOT_PATH = "/";

    private final boolean allowPrivateHttp;

    McpEndpointPolicy(boolean allowPrivateHttp) {
        this.allowPrivateHttp = allowPrivateHttp;
    }

    String requireCoreBaseUrl(String value) {
        URI uri = parse(value, "FRAMEWORK_CORE_BASE_URL");
        if (!isTransportAllowed(uri) || uri.getQuery() != null || uri.getFragment() != null) {
            throw invalid("FRAMEWORK_CORE_BASE_URL");
        }
        return stripTrailingSlash(uri.normalize().toString());
    }

    String requireResourceUri(String value) {
        URI uri = parse(value, "FRAMEWORK_MCP_RESOURCE_URI");
        if (!isTransportAllowed(uri)
                || uri.getQuery() != null
                || uri.getFragment() != null
                || !MCP_PATH.equals(stripTrailingSlash(uri.getPath()))) {
            throw invalid("FRAMEWORK_MCP_RESOURCE_URI");
        }
        return stripTrailingSlash(uri.normalize().toString());
    }

    void requireOrigin(String value) {
        URI uri = parse(value, "MCP origin");
        String path = uri.getRawPath();
        if (!isTransportAllowed(uri)
                || (path != null && !path.isEmpty() && !ROOT_PATH.equals(path))
                || uri.getQuery() != null
                || uri.getFragment() != null
                || value.contains("*")) {
            throw invalid("MCP origin");
        }
    }

    private URI parse(String value, String label) {
        if (value == null || value.isBlank()) throw invalid(label);
        URI uri;
        try {
            uri = URI.create(value.trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(label + " is not a valid absolute URI", exception);
        }
        if (!uri.isAbsolute() || uri.getHost() == null || uri.getUserInfo() != null)
            throw invalid(label);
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

    private String stripTrailingSlash(String value) {
        String result = value;
        while (result.endsWith(ROOT_PATH)) result = result.substring(0, result.length() - 1);
        return result;
    }

    private IllegalArgumentException invalid(String label) {
        return new IllegalArgumentException(
                label
                        + " must use HTTPS; HTTP is limited to loopback or explicitly enabled RFC1918 test addresses");
    }
}
