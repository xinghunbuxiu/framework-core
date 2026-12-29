package io.framework.integration.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.integration.IntegrationConnectionAccess;
import io.framework.api.integration.SyncFieldMapper;
import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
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
 * 单实例 LOCAL 完成：仅 INBOUND ACCEPTED → COMPLETED（ADR-0115/0119/0121）。 须有 Sync mapping；应用 response
 * 规则后写入 responseJson。 OUTBOUND 须经 Gate {@code sync.execute} 远程执行，不在此空跑完成。 仅在 {@code
 * io.framework.integration} ACTIVE（独占 SPI 已注册）时工作。
 */
@Component
public class IntegrationSyncCompletionRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(IntegrationSyncCompletionRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.integration";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final IntegrationConnectionAccess connections;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int batchSize;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-integration-sync-completion");
                        thread.setDaemon(true);
                        return thread;
                    });

    public IntegrationSyncCompletionRunner(
            IntegrationConnectionService connections,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.integration.sync.completion.poll-interval-ms:2000}")
                    long intervalMillis,
            @Value("${framework.integration.sync.completion.batch-size:50}") int batchSize) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.integration.sync.completion.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException(
                    "framework.integration.sync.completion.batch-size must be 1..500");
        this.connections = connections;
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
            LOGGER.warn("Integration Sync completion drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        for (IntegrationConnectionAccess.SyncJob job :
                connections.listAcceptedSyncJobs(batchSize)) {
            if (!IntegrationConnectionAccess.SYNC_DIRECTION_INBOUND.equals(job.direction()))
                continue;
            try {
                completeInboundMapped(job);
            } catch (RuntimeException exception) {
                try {
                    connections.markSyncFailed(job.jobId(), job.ownerAppCode(), job.revision());
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn(
                        "Integration Sync LOCAL completion failed for {}: {}",
                        job.jobId(),
                        exception.toString());
            }
        }
    }

    private void completeInboundMapped(IntegrationConnectionAccess.SyncJob job) {
        IntegrationConnectionAccess.SyncMapping mapping =
                connections
                        .findSyncMapping(job.connectionId(), job.ownerAppCode(), job.resourceType())
                        .orElseThrow(() -> new IllegalArgumentException("Sync mapping not found"));
        JsonNode spec;
        try {
            spec = MAPPER.readTree(mapping.specJson());
        } catch (Exception exception) {
            throw new IllegalArgumentException("Sync mapping spec must be JSON", exception);
        }
        SyncFieldMapper.validateSpec(spec);
        JsonNode responseRules = spec.get("response");
        ObjectNode responseNode =
                MAPPER.createObjectNode()
                        .put("body", job.requestJson() == null ? "" : job.requestJson());
        if (!responseRules.isEmpty()) {
            responseNode.set("mapped", SyncFieldMapper.apply(job.requestJson(), responseRules));
        }
        connections.finishInboundSyncMapped(
                job.jobId(), job.ownerAppCode(), job.revision(), responseNode.toString());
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
