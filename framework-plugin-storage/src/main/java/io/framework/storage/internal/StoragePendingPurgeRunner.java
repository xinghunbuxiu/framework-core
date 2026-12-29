package io.framework.storage.internal;

import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.storage.StorageObjectAccess;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 过期 PENDING 预签名预约清理（ADR-0139）。S3 blob 删除需凭证，此处仅删元数据（credentials=null）。 */
@Component
public class StoragePendingPurgeRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(StoragePendingPurgeRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.storage";

    private final StorageObjectAccess objects;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-storage-pending-purge");
                        thread.setDaemon(true);
                        return thread;
                    });

    public StoragePendingPurgeRunner(
            StorageObjectService objects,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.storage.pending-purge.poll-interval-ms:30000}")
                    long intervalMillis) {
        if (intervalMillis < 1000)
            throw new IllegalArgumentException(
                    "framework.storage.pending-purge.poll-interval-ms must be >= 1000");
        this.objects = objects;
        this.exclusiveHostStores = exclusiveHostStores;
        this.intervalMillis = intervalMillis;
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
            LOGGER.warn("Storage pending purge failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        int removed = objects.purgeExpiredPending(null);
        if (removed > 0) LOGGER.info("Purged {} expired storage pending reservations", removed);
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
