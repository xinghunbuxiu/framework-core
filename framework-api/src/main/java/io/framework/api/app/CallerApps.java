package io.framework.api.app;

import io.framework.api.security.AuthenticatedContext;
import java.util.Optional;
import java.util.UUID;

/**
 * 从认证上下文读取已由 Host 写入的 CallerApp 属性（ADR-0161）。
 *
 * <p>属性键：{@code appNodeId}、{@code appCode}（即 ownerAppCode）。 由 SERVICE 令牌校验路径填充；插件不得从请求参数自行构造。
 */
public final class CallerApps {
    public static final String ATTR_APP_NODE_ID = "appNodeId";
    public static final String ATTR_APP_CODE = "appCode";

    private CallerApps() {}

    public static CallerApp require(AuthenticatedContext context) {
        return find(context)
                .orElseThrow(
                        () ->
                                new CallerAppRequiredException(
                                        "Trusted CallerApp is required on AuthenticatedContext"));
    }

    public static Optional<CallerApp> find(AuthenticatedContext context) {
        if (context == null || context.attributes() == null) return Optional.empty();
        Object nodeRaw = context.attributes().get(ATTR_APP_NODE_ID);
        Object codeRaw = context.attributes().get(ATTR_APP_CODE);
        if (nodeRaw == null || codeRaw == null) return Optional.empty();
        String nodeText = String.valueOf(nodeRaw).trim();
        String code = String.valueOf(codeRaw).trim();
        if (nodeText.isEmpty() || code.isEmpty()) return Optional.empty();
        try {
            return Optional.of(new CallerApp(UUID.fromString(nodeText), code));
        } catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
    }

    /**
     * 若请求携带 ownerAppCode，必须与可信 CallerApp 一致。
     *
     * @return 可信 ownerAppCode
     */
    public static String requireOwnerAppCode(
            AuthenticatedContext context, String requestedOwnerAppCode) {
        CallerApp caller = require(context);
        if (requestedOwnerAppCode != null
                && !requestedOwnerAppCode.isBlank()
                && !caller.ownerAppCode().equals(requestedOwnerAppCode.trim()))
            throw new CallerAppMismatchException(
                    "Request ownerAppCode does not match authenticated App");
        return caller.ownerAppCode();
    }

    public static final class CallerAppRequiredException extends IllegalArgumentException {
        public CallerAppRequiredException(String message) {
            super(message);
        }
    }

    public static final class CallerAppMismatchException extends IllegalArgumentException {
        public CallerAppMismatchException(String message) {
            super(message);
        }
    }
}
