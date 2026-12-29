package io.framework.auth.internal.human;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 过期 delegated HUMAN assertion 行有界清理（ADR-0020 / 0158）。 不触及通用审计/WORM；仅删除 {@code expires_at} 早于
 * cutoff 的运营生命周期行。
 */
@Component
public class DelegatedHumanAssertionCleanupScheduler {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(DelegatedHumanAssertionCleanupScheduler.class);

    private final DelegatedHumanAssertionService assertions;

    private final Duration retention;

    private final int batchSize;

    public DelegatedHumanAssertionCleanupScheduler(
            DelegatedHumanAssertionService assertions,
            @Value("${framework.auth.delegated-assertion-retention:PT24H}") Duration retention,
            @Value("${framework.auth.delegated-assertion-cleanup-batch-size:500}") int batchSize) {
        if (retention == null || retention.isNegative() || retention.isZero())
            throw new IllegalArgumentException(
                    "framework.auth.delegated-assertion-retention must be a positive duration");
        if (retention.compareTo(Duration.ofDays(30)) > 0)
            throw new IllegalArgumentException(
                    "framework.auth.delegated-assertion-retention must be <= PT30D");
        if (batchSize < 1 || batchSize > 5_000)
            throw new IllegalArgumentException(
                    "framework.auth.delegated-assertion-cleanup-batch-size must be 1..5000");
        this.assertions = assertions;
        this.retention = retention;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${framework.auth.delegated-assertion-cleanup-interval:300000}")
    public void purgeExpiredAssertions() {
        OffsetDateTime cutoff = OffsetDateTime.now(ZoneOffset.UTC).minus(retention);
        int removed = assertions.purgeExpired(cutoff, batchSize);
        if (removed > 0)
            LOGGER.info(
                    "Purged {} expired delegated HUMAN assertion row(s) before {}",
                    removed,
                    cutoff);
    }
}
