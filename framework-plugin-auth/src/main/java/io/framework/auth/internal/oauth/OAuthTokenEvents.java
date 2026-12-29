package io.framework.auth.internal.oauth;

import io.framework.api.security.AuthenticationEvents;
import io.framework.api.security.CorrelationContext;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Emits secret-free OAuth runtime events through the optional platform observability port. */
@Service
public class OAuthTokenEvents {

    @Autowired(required = false)
    private AuthenticationEvents runtimeEvents;

    public void emitAuth(
            String component,
            String operation,
            AuthenticationEvents.Outcome outcome,
            String reasonCode,
            UUID humanNodeId,
            Integer httpStatus,
            String diagnostic) {
        if (runtimeEvents == null) return;
        runtimeEvents.recordAuthEvent(
                CorrelationContext.current(),
                component,
                operation,
                outcome,
                reasonCode,
                humanNodeId,
                null,
                httpStatus);
    }
}
