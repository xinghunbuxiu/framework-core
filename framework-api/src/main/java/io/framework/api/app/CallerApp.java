package io.framework.api.app;

import java.util.Objects;
import java.util.UUID;

/**
 * 可信调用方 APP（ADR-0161）。
 *
 * <p>仅允许从 {@link io.framework.api.security.AuthenticatedContext} 解析；
 * 请求体中的 {@code ownerAppCode} 不是身份凭证。
 */
public record CallerApp(UUID appNodeId, String ownerAppCode) {
    public CallerApp {
        Objects.requireNonNull(appNodeId, "appNodeId");
        if (ownerAppCode == null || ownerAppCode.isBlank())
            throw new IllegalArgumentException("ownerAppCode is required");
        ownerAppCode = ownerAppCode.trim();
    }
}
