package io.framework.integration;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

/**
 * 出站 HTTP 目标地址策略：拒绝 loopback / private / link-local / 保留与云元数据地址。
 */
final class OutboundAddressPolicy {
    private final boolean allowLoopback;

    OutboundAddressPolicy() {
        this(false);
    }

    OutboundAddressPolicy(boolean allowLoopback) {
        this.allowLoopback = allowLoopback;
    }

    static OutboundAddressPolicy allowingLoopbackForTests() {
        return new OutboundAddressPolicy(true);
    }

    void requirePublicRoutable(InetAddress address) {
        if (address == null)
            throw new IllegalArgumentException("Resolved address is required");
        if (address.isAnyLocalAddress())
            throw new IllegalArgumentException("Outbound target must not be the unspecified address");
        if (address.isMulticastAddress())
            throw new IllegalArgumentException("Outbound target must not be a multicast address");
        if (address.isLoopbackAddress()) {
            if (allowLoopback)
                return;
            throw new IllegalArgumentException("Outbound target must not be a loopback address");
        }
        if (address.isLinkLocalAddress())
            throw new IllegalArgumentException("Outbound target must not be a link-local address");
        if (address.isSiteLocalAddress())
            throw new IllegalArgumentException("Outbound target must not be a private site-local address");
        if (isUniqueLocalIpv6(address))
            throw new IllegalArgumentException("Outbound target must not be a unique-local IPv6 address");
        if (isCarrierGradeNat(address) || isDocumentationOrReserved(address))
            throw new IllegalArgumentException("Outbound target must not be a reserved or non-routable address");
    }

    private static boolean isUniqueLocalIpv6(InetAddress address) {
        if (!(address instanceof Inet6Address ipv6))
            return false;
        byte[] bytes = ipv6.getAddress();
        // fc00::/7
        return bytes.length == 16 && (bytes[0] & (byte) 0xfe) == (byte) 0xfc;
    }

    private static boolean isCarrierGradeNat(InetAddress address) {
        if (!(address instanceof Inet4Address ipv4))
            return false;
        byte[] bytes = ipv4.getAddress();
        // 100.64.0.0/10
        return (bytes[0] & 0xff) == 100 && ((bytes[1] & 0xff) & 0xc0) == 64;
    }

    private static boolean isDocumentationOrReserved(InetAddress address) {
        if (!(address instanceof Inet4Address ipv4))
            return false;
        int a = ipv4.getAddress()[0] & 0xff;
        int b = ipv4.getAddress()[1] & 0xff;
        int c = ipv4.getAddress()[2] & 0xff;
        // 0.0.0.0/8
        if (a == 0)
            return true;
        // 192.0.0.0/24, 192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24
        if (a == 192 && b == 0 && (c == 0 || c == 2))
            return true;
        if (a == 198 && b == 51 && c == 100)
            return true;
        if (a == 203 && b == 0 && c == 113)
            return true;
        // 198.18.0.0/15 benchmark
        if (a == 198 && (b == 18 || b == 19))
            return true;
        // 240.0.0.0/4 reserved
        return a >= 240;
    }
}
