package io.framework.core.plugin;

import java.security.PublicKey;
import java.util.List;

/**
 * 发布者验签受信公钥来源（配置 + 可选持久目录，ADR-0085/0090）。
 */
@FunctionalInterface
public interface PublisherTrustKeySource {
    List<PublicKey> activePublicKeys();

    static PublisherTrustKeySource of(List<PublicKey> keys) {
        List<PublicKey> copy = List.copyOf(keys == null ? List.of() : keys);
        return () -> copy;
    }
}
