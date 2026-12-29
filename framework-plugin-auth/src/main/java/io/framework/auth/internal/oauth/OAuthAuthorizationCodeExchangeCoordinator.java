package io.framework.auth.internal.oauth;

import io.framework.api.security.CorrelationContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Places OAuth code exchange and rejection recording in separate transaction boundaries. Rejection
 * recording runs only after the exchange transaction has rolled back.
 */
@Service
public class OAuthAuthorizationCodeExchangeCoordinator {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(OAuthAuthorizationCodeExchangeCoordinator.class);

    private final OAuthTokenService tokens;

    private final OAuthAuthorizationCodeAuditRepository audit;

    private final TransactionTemplate exchangeTransaction;

    private final TransactionTemplate rejectionAuditTransaction;

    public OAuthAuthorizationCodeExchangeCoordinator(
            OAuthTokenService tokens,
            OAuthAuthorizationCodeAuditRepository audit,
            PlatformTransactionManager transactionManager) {
        this.tokens = tokens;
        this.audit = audit;
        this.exchangeTransaction = new TransactionTemplate(transactionManager);
        this.exchangeTransaction.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.rejectionAuditTransaction = new TransactionTemplate(transactionManager);
        this.rejectionAuditTransaction.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public OAuthTokenService.TokenResponse exchange(
            OAuthTokenService.TokenRequest request, String authorizationHeader) {
        try {
            return exchangeTransaction.execute(
                    status -> tokens.exchangeAuthorizationCode(request, authorizationHeader));
        } catch (OAuthAuthorizationCodeExchangeException failure) {
            try {
                rejectionAuditTransaction.execute(
                        status -> {
                            audit.append(
                                    new OAuthAuthorizationCodeAuditRepository.Event(
                                            failure.authorizationCodeId(),
                                            failure.grantId(),
                                            failure.clientId(),
                                            failure.outcome(),
                                            failure.reasonCode(),
                                            CorrelationContext.current()));
                            return null;
                        });
            } catch (RuntimeException auditFailure) {
                // Never replace the OAuth rejection with an observability failure.
                LOGGER.warn(
                        "OAuth code rejection audit persistence failed; rejection is unaffected");
            }
            throw failure;
        }
    }
}
