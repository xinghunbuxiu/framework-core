package io.framework.core.authorization.audit;

import static io.framework.core.authorization.audit.AuthorizationDecisionAuditAttributes.ATTR_APP_NODE_ID;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Applies the reader identity boundary before delegating scoped queries to the repository. */
@Service
public class AuthorizationDecisionAuditService {
    private final AuthorizationDecisionAuditRepository audits;
    private final PlatformAdministratorGuard administratorGuard;

    public AuthorizationDecisionAuditService(
            AuthorizationDecisionAuditRepository audits,
            PlatformAdministratorGuard administratorGuard) {
        this.audits = audits;
        this.administratorGuard = administratorGuard;
    }

    public AuthorizationDecisionAuditRepository.AuditPage readHuman(
            AuthorizationDecisionAuditRepository.AuditFilter filter,
            int page,
            int size,
            AuthenticatedContext context) {
        if (context == null
                || context.humanNodeId() == null
                || context.serviceNodeId() != null
                || context.clientId() != null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A single authenticated HUMAN principal is required to read HUMAN audit events");
        }
        if (administratorGuard.isHumanAdministrator(context))
            return audits.findAllForPlatformAdministrator(filter, page, size);
        return audits.findForHuman(context.humanNodeId(), filter, page, size);
    }

    public AuthorizationDecisionAuditRepository.AuditPage readApp(
            AuthorizationDecisionAuditRepository.AuditFilter filter,
            int page,
            int size,
            AuthenticatedContext context) {
        if (context == null
                || context.serviceNodeId() == null
                || context.clientId() == null
                || context.humanNodeId() != null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "A single authenticated SERVICE principal is required to read App audit events");
        }
        Object appValue = context.attributes().get(ATTR_APP_NODE_ID);
        if (!(appValue instanceof String appText) || appText.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Validated SERVICE context does not contain an App identity");
        }
        final UUID appNodeId;
        try {
            appNodeId = UUID.fromString(appText);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Validated SERVICE context contains an invalid App identity",
                    exception);
        }
        return audits.findForApp(appNodeId, filter, page, size);
    }
}
