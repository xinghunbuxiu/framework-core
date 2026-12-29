package io.framework.search.internal;

import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.search.SearchIndexAccess;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 单实例查询执行：ACCEPTED → 本地检索 → COMPLETED(+hits) / FAILED（ADR-0134）。 仅在 {@code io.framework.search}
 * ACTIVE 时工作。
 */
@Component
public class SearchCompletionRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(SearchCompletionRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.search";

    private final SearchIndexAccess indexes;

    private final SearchQueryExecutor executorBackend;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int batchSize;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-search-completion");
                        thread.setDaemon(true);
                        return thread;
                    });

    public SearchCompletionRunner(
            SearchIndexService indexes,
            SearchQueryExecutor executorBackend,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.search.completion.poll-interval-ms:2000}") long intervalMillis,
            @Value("${framework.search.completion.batch-size:50}") int batchSize) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.search.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException(
                    "framework.search.completion.batch-size must be 1..500");
        this.indexes = indexes;
        this.executorBackend = executorBackend;
        this.exclusiveHostStores = exclusiveHostStores;
        this.intervalMillis = intervalMillis;
        this.batchSize = batchSize;
    }

    @EventListener(PluginActivatedEvent.class)
    public void start() {
        executor.scheduleWithFixedDelay(
                this::drainSafely, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
    }

    void drainSafely() {
        try {
            drainOnce();
        } catch (RuntimeException exception) {
            LOGGER.warn("Search completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (SearchIndexAccess.Query query : indexes.listAccepted(batchSize)) {
            try {
                String resultJson = executorBackend.execute(query);
                indexes.markCompleted(
                        query.queryId(), query.ownerAppCode(), query.revision(), resultJson);
            } catch (RuntimeException exception) {
                try {
                    indexes.markFailed(
                            query.queryId(),
                            query.ownerAppCode(),
                            query.revision(),
                            exception.toString());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn(
                        "Search query execution failed for {}: {}",
                        query.queryId(),
                        exception.toString());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    @Override
    public java.util.Collection<java.util.concurrent.ExecutorService> executors() {
        return java.util.List.of(executor);
    }
}
