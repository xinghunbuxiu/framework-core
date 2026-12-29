package io.framework.auth.internal;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Periodic ACTIVE → EXPIRED housekeeping for Session / Refresh / OAuth Grant (ADR-0169). */
@Component
public class AuthNaturalExpiryScheduler {
    private final AuthNaturalExpiryService expiry;

    public AuthNaturalExpiryScheduler(AuthNaturalExpiryService expiry) {
        this.expiry = expiry;
    }

    @Scheduled(fixedDelayString = "${framework.auth.natural-expiry-scan-interval:60000}")
    @Transactional
    public void expireDue() {
        expiry.expireDue();
    }
}
