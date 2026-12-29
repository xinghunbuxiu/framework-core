package io.framework.api.app;

import io.framework.api.security.AuthenticatedContext;
import java.util.Objects;
import java.util.Optional;

/**
 * 请求级 App 作用域（ADR-0167）。由 Core Gate 在鉴权成功后绑定；Host 存据此隔离。
 *
 * <p>插件业务代码不应进入/退出本作用域；单测直接调 handler 时可 {@link #enter(AuthenticatedContext)}。
 */
public final class AppScope {
    private static final ThreadLocal<CallerApp> CURRENT = new ThreadLocal<>();

    private AppScope() {}

    public static void enter(CallerApp caller) {
        if (caller == null) throw new IllegalArgumentException("caller is required");
        CURRENT.set(caller);
    }

    /** 从可信上下文进入；无 CallerApp 时保持未绑定（平台管理员等路径）。 */
    public static void enterIfPresent(AuthenticatedContext context) {
        CallerApps.find(context).ifPresent(AppScope::enter);
    }

    public static void enter(AuthenticatedContext context) {
        enter(CallerApps.require(context));
    }

    /**
     * 打开隔离的请求作用域，关闭时恢复进入前的作用域。
     *
     * <p>鉴权上下文不含 {@link CallerApp} 时会主动解除当前线程绑定，防止复用线程继承其他请求的 owner。调用方必须配合 try-with-resources
     * 使用返回句柄，使嵌套 Gate 调用退出后恢复外层 owner。
     */
    public static Scope open(AuthenticatedContext context) {
        Optional<CallerApp> caller =
                CallerApps.find(Objects.requireNonNull(context, "context is required"));
        CallerApp previous = CURRENT.get();
        CURRENT.remove();
        caller.ifPresent(CURRENT::set);
        return new Scope(previous);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static Optional<CallerApp> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static boolean isBound() {
        return CURRENT.get() != null;
    }

    public static String requireOwnerAppCode() {
        CallerApp caller = CURRENT.get();
        if (caller == null)
            throw new AppScopeRequiredException("AppScope is not bound; Gate must bind CallerApp");
        return caller.ownerAppCode();
    }

    /** Host 存解析 owner：绑定期间强制 AppScope；未绑定则要求显式 owner（runner/内部）。 */
    public static String resolveOwnerAppCode(String explicitOwnerAppCode) {
        CallerApp scoped = CURRENT.get();
        if (scoped != null) {
            if (explicitOwnerAppCode != null
                    && !explicitOwnerAppCode.isBlank()
                    && !scoped.ownerAppCode().equals(explicitOwnerAppCode.trim()))
                throw new AppScopeMismatchException(
                        "Explicit ownerAppCode does not match bound AppScope");
            return scoped.ownerAppCode();
        }
        if (explicitOwnerAppCode == null || explicitOwnerAppCode.isBlank())
            throw new AppScopeRequiredException(
                    "ownerAppCode is required when AppScope is not bound");
        return explicitOwnerAppCode.trim();
    }

    public static final class AppScopeRequiredException extends IllegalStateException {
        public AppScopeRequiredException(String message) {
            super(message);
        }
    }

    public static final class AppScopeMismatchException extends IllegalArgumentException {
        public AppScopeMismatchException(String message) {
            super(message);
        }
    }

    /** {@link #open(AuthenticatedContext)} 返回的可恢复请求作用域句柄。 */
    public static final class Scope implements AutoCloseable {
        private final CallerApp previous;
        private boolean closed;

        private Scope(CallerApp previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (closed) return;
            CURRENT.remove();
            if (previous != null) CURRENT.set(previous);
            closed = true;
        }
    }
}
