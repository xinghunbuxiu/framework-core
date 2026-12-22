package io.framework.core.device;

import io.framework.api.device.DeviceAccess;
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
 * 单实例命令投递：ACCEPTED → LocalDeviceTransport → COMPLETED / FAILED（ADR-0137）。
 * 仅在 {@code io.framework.device} ACTIVE 时工作。
 */
@Component
public class DeviceCommandDeliveryRunner {
    private static final Logger log = LoggerFactory.getLogger(DeviceCommandDeliveryRunner.class);
    private static final String OWNER_PLUGIN_ID = "io.framework.device";

    private final DeviceAccess devices;
    private final LocalDeviceTransport transport;
    private final ExclusiveHostStoreSpiLifecycle exclusiveHostStores;
    private final long intervalMillis;
    private final int batchSize;
    private final ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "framework-device-command-delivery");
            thread.setDaemon(true);
            return thread;
        });

    public DeviceCommandDeliveryRunner(
        DeviceRegistryService devices,
        LocalDeviceTransport transport,
        ExclusiveHostStoreSpiLifecycle exclusiveHostStores,
        @Value("${framework.device.command.poll-interval-ms:2000}") long intervalMillis,
        @Value("${framework.device.command.batch-size:50}") int batchSize
    ) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException("framework.device.command.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException("framework.device.command.batch-size must be 1..500");
        this.devices = devices;
        this.transport = transport;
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
            log.warn("Device command delivery drain failed: {}", exception.toString());
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID))
            return;
        for (DeviceAccess.Command command : devices.listAcceptedCommands(batchSize)) {
            try {
                String result = transport.deliver(command);
                devices.markCommandCompleted(command.commandId(), command.revision(), result);
            } catch (RuntimeException exception) {
                try {
                    String failure = "{\"transport\":\"none\",\"error\":"
                        + jsonString(exception.toString()) + "}";
                    devices.markCommandFailed(command.commandId(), command.revision(), failure);
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                log.warn("Device command delivery failed for {}: {}",
                    command.commandId(), exception.toString());
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    private static String jsonString(String value) {
        if (value == null)
            return "\"unknown\"";
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
