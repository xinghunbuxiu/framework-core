package io.framework.integration;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** 出站 URL 校验：协议限制 + DNS 解析结果检查，连接前拒绝受限目标。 重定向由调用方禁用；本守卫在每次出站前对最终 URI 执行。 */
final class OutboundUrlGuard {
    private static final Set<String> HTTP_SCHEMES = Set.of("http", "https");
    private final OutboundAddressPolicy policy;
    private final Function<String, InetAddress[]> resolver;

    OutboundUrlGuard() {
        this(new OutboundAddressPolicy(), OutboundUrlGuard::defaultResolve);
    }

    OutboundUrlGuard(OutboundAddressPolicy policy) {
        this(policy, OutboundUrlGuard::defaultResolve);
    }

    OutboundUrlGuard(OutboundAddressPolicy policy, Function<String, InetAddress[]> resolver) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.resolver = Objects.requireNonNull(resolver, "resolver");
    }

    static OutboundUrlGuard allowingLoopbackForTests() {
        return new OutboundUrlGuard(OutboundAddressPolicy.allowingLoopbackForTests());
    }

    void assertSafe(URI target) {
        Objects.requireNonNull(target, "target");
        if (!target.isAbsolute())
            throw new IllegalArgumentException("Outbound URL must be absolute");
        String scheme =
                target.getScheme() == null ? "" : target.getScheme().toLowerCase(Locale.ROOT);
        if (!HTTP_SCHEMES.contains(scheme))
            throw new IllegalArgumentException("Outbound URL scheme must be http or https");
        if (target.getRawUserInfo() != null)
            throw new IllegalArgumentException("Outbound URL must not include userinfo");
        String host = target.getHost();
        if (host == null || host.isBlank())
            throw new IllegalArgumentException("Outbound URL host is required");
        InetAddress[] addresses;
        try {
            addresses = resolver.apply(host.trim());
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
            throw new IllegalArgumentException("Outbound DNS resolution failed: " + host, cause);
        }
        if (addresses == null || addresses.length == 0)
            throw new IllegalArgumentException(
                    "Outbound DNS resolution returned no addresses: " + host);
        for (InetAddress address : addresses) policy.requirePublicRoutable(address);
    }

    private static InetAddress[] defaultResolve(String host) {
        try {
            return InetAddress.getAllByName(host);
        } catch (UnknownHostException exception) {
            throw new IllegalArgumentException(
                    "Outbound DNS resolution failed: " + host, exception);
        }
    }
}
