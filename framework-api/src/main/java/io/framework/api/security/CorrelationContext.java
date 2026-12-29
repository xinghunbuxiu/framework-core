package io.framework.api.security;

import java.util.UUID;

/**
 * Request-scoped correlation identifier.
 *
 * <p>The servlet request attribute is the durable source of truth. The ThreadLocal is a convenience
 * for synchronous code and is always cleared when the servlet filter exits.
 */
public final class CorrelationContext {
    public static final String REQUEST_ATTRIBUTE =
            "io.framework.core.observability.context.CorrelationContext.correlationId";
    private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

    private CorrelationContext() {}

    public static UUID current() {
        return CURRENT.get();
    }

    public static void bind(UUID correlationId) {
        CURRENT.set(correlationId);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
