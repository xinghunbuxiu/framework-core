package io.framework.core.reporting;

import io.framework.api.reporting.ReportingReportAccess;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 单实例 LOCAL 完成：ACCEPTED → COMPLETED（ADR-0062）。
 * 仅在 {@code io.framework.reporting} ACTIVE（独占 SPI 已注册）时工作。
 */
@Component
public class ReportingCompletionRunner {
    private static final Logger log = LoggerFactory.getLogger(ReportingCompletionRunner.class);
    private static final String OWNER_PLUGIN_ID = "io.framework.reporting";

    private final ReportingReportAccess reports;
    private final ExclusiveHostStoreSpiLifecycle exclusiveHostStores;
    private final long intervalMillis;
    private final int batchSize;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "framework-reporting-completion");
            thread.setDaemon(true);
            return thread;
        });

    public ReportingCompletionRunner(
        ReportingReportService reports,
        ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
        @Value("${framework.reporting.completion.poll-interval-ms:2000}") long intervalMillis,
        @Value("${framework.reporting.completion.batch-size:50}") int batchSize
    ) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException("framework.reporting.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.reporting.completion.batch-size must be 1..500");
        this.reports = reports;
        this.exclusiveHostStores = exclusiveHostStores;
        this.intervalMillis = intervalMillis;
        this.batchSize = batchSize;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        executor.scheduleWithFixedDelay(this::drainSafely, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    void drainSafely() {
        try {
            drainOnce();
        } catch (RuntimeException exception) {
            log.warn("Reporting completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID))
            return;
        for (ReportingReportAccess.Export export : reports.listAccepted(batchSize)) {
            try {
                reports.markCompleted(export.exportId(), export.revision());
            } catch (RuntimeException exception) {
                try {
                    reports.markFailed(export.exportId(), export.revision());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                log.warn("Reporting LOCAL completion failed for {}: {}",
                    export.exportId(), exception.toString());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
