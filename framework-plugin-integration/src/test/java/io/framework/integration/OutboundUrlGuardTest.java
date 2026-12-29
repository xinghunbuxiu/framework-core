package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;

class OutboundUrlGuardTest {

    @Test
    void rejectsLoopbackPrivateLinkLocalAndMetadata() throws Exception {
        OutboundAddressPolicy policy = new OutboundAddressPolicy();
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("127.0.0.1")));
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("10.0.0.1")));
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("192.168.1.10")));
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("172.16.5.5")));
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("169.254.169.254")));
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("100.64.1.1")));
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("0.0.0.0")));
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("::1")));
        assertThrows(
                IllegalArgumentException.class,
                () -> policy.requirePublicRoutable(InetAddress.getByName("fc00::1")));
    }

    @Test
    void acceptsPublicAddress() throws Exception {
        OutboundAddressPolicy policy = new OutboundAddressPolicy();
        assertDoesNotThrow(() -> policy.requirePublicRoutable(InetAddress.getByName("8.8.8.8")));
    }

    @Test
    void guardRejectsWhenDnsReturnsPrivate() {
        OutboundUrlGuard guard =
                new OutboundUrlGuard(
                        new OutboundAddressPolicy(),
                        host -> {
                            try {
                                return new InetAddress[] {InetAddress.getByName("10.1.2.3")};
                            } catch (UnknownHostException exception) {
                                throw new IllegalArgumentException(exception);
                            }
                        });
        IllegalArgumentException thrown =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> guard.assertSafe(URI.create("https://evil.example.test/path")));
        assertTrue(
                thrown.getMessage().contains("private")
                        || thrown.getMessage().contains("site-local"));
    }

    @Test
    void guardAcceptsWhenDnsReturnsPublic() {
        OutboundUrlGuard guard =
                new OutboundUrlGuard(
                        new OutboundAddressPolicy(),
                        host -> {
                            try {
                                return new InetAddress[] {InetAddress.getByName("1.1.1.1")};
                            } catch (UnknownHostException exception) {
                                throw new IllegalArgumentException(exception);
                            }
                        });
        assertDoesNotThrow(() -> guard.assertSafe(URI.create("https://api.example.test/v1")));
    }

    @Test
    void loopbackAllowedOnlyInTestPolicy() throws Exception {
        OutboundAddressPolicy strict = new OutboundAddressPolicy();
        assertThrows(
                IllegalArgumentException.class,
                () -> strict.requirePublicRoutable(InetAddress.getByName("127.0.0.1")));
        assertDoesNotThrow(
                () ->
                        OutboundAddressPolicy.allowingLoopbackForTests()
                                .requirePublicRoutable(InetAddress.getByName("127.0.0.1")));
    }
}
