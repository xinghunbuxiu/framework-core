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
 * 单实例导出执行：ACCEPTED → 本地制品 → COMPLETED / FAILED（ADR-0135）。
 */
@Component
public class ReportingCompletionRunner {
    private static final Logger log = LoggerFactory.getLogger(ReportingCompletionRunner.class);
    private static final String OWNER_PLUGIN_ID = "io.framework.reporting";

    private final ReportingReportAccess reports;
    private final LocalReportingExporter exporter;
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
        LocalReportingExporter exporter,
        ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
        @Value("${framework.reporting.completion.poll-interval-ms:2000}") long intervalMillis,
        @Value("${framework.reporting.completion.batch-size:50}") int batchSize
    ) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException("framework.reporting.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.reporting.completion.batch-size must be 1..500");
        this.reports = reports;
        this.exporter = exporter;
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
                String artifact = exporter.export(export);
                reports.markCompleted(export.exportId(), export.ownerAppCode(), export.revision(), artifact);
            } catch (RuntimeException exception) {
                try {
                    reports.markFailed(export.exportId(), export.ownerAppCode(), export.revision(),
                        exception.toString());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                log.warn("Reporting export failed for {}: {}",
                    export.exportId(), exception.toString());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }
}
