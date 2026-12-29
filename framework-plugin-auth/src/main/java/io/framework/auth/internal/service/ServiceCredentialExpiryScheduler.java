package io.framework.auth.internal.service;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class ServiceCredentialExpiryScheduler {
    private final ServiceCredentialService credentials;

    public ServiceCredentialExpiryScheduler(ServiceCredentialService credentials) {
        this.credentials = credentials;
    }

    @Scheduled(fixedDelayString = "${framework.auth.credential-expiry-scan-interval:60000}")
    @Transactional
    public void expireDueCredentials() {
        credentials.expireDue();
    }
}
