package io.framework.device.internal;

import io.framework.api.device.DeviceAccess;
import io.framework.api.plugin.PluginActivatedEvent;
import io.framework.api.plugin.PluginRuntimeAccess;
import io.framework.api.security.DiagnosticRedaction;
import jakarta.annotation.PreDestroy;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 单实例命令投递：ACCEPTED → DISPATCHED → COMPLETED / FAILED；DISPATCHED 超时失败（ADR-0137/0156）。 仅在 {@code
 * io.framework.device} ACTIVE 时工作。
 */
@Component
public class DeviceCommandDeliveryRunner implements io.framework.api.plugin.PluginWorker {

    private static final Logger LOGGER = LoggerFactory.getLogger(DeviceCommandDeliveryRunner.class);

    private static final String OWNER_PLUGIN_ID = "io.framework.device";

    private final DeviceAccess devices;

    private final LocalDeviceTransport transport;

    private final PluginRuntimeAccess exclusiveHostStores;

    private final long intervalMillis;

    private final int batchSize;

    private final int dispatchTimeoutSeconds;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "framework-device-command-delivery");
                        thread.setDaemon(true);
                        return thread;
                    });

    public DeviceCommandDeliveryRunner(
            DeviceRegistryService devices,
            LocalDeviceTransport transport,
            PluginRuntimeAccess exclusiveHostStores,
            @Value("${framework.device.command.poll-interval-ms:2000}") long intervalMillis,
            @Value("${framework.device.command.batch-size:50}") int batchSize,
            @Value("${framework.device.command.dispatch-timeout-seconds:300}")
                    int dispatchTimeoutSeconds) {
        if (intervalMillis < 200)
            throw new IllegalArgumentException(
                    "framework.device.command.poll-interval-ms must be >= 200");
        if (batchSize < 1 || batchSize > 500)
            throw new IllegalArgumentException(
                    "framework.device.command.batch-size must be 1..500");
        if (dispatchTimeoutSeconds < 5 || dispatchTimeoutSeconds > 86_400)
            throw new IllegalArgumentException(
                    "framework.device.command.dispatch-timeout-seconds must be 5..86400");
        this.devices = devices;
        this.transport = transport;
        this.exclusiveHostStores = exclusiveHostStores;
        this.intervalMillis = intervalMillis;
        this.batchSize = batchSize;
        this.dispatchTimeoutSeconds = dispatchTimeoutSeconds;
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
            LOGGER.warn(
                    "Device command delivery drain failed: {}",
                    DiagnosticRedaction.redact(exception.toString()));
        }
    }

    void drainOnce() {
        if (!exclusiveHostStores.isRegisteredForOwner(OWNER_PLUGIN_ID)) return;
        deliverAccepted();
        failTimedOutDispatched();
    }

    private void deliverAccepted() {
        for (DeviceAccess.Command command : devices.listAcceptedCommands(batchSize)) {
            DeviceAccess.Command dispatched;
            try {
                dispatched =
                        devices.markCommandDispatched(
                                command.commandId(), command.ownerAppCode(), command.revision());
            } catch (RuntimeException exception) {
                LOGGER.warn(
                        "Device command dispatch claim failed for {}: {}",
                        command.commandId(),
                        DiagnosticRedaction.redact(exception.toString()));
                continue;
            }
            try {
                String result = transport.deliver(dispatched);
                devices.markCommandCompleted(
                        dispatched.commandId(),
                        dispatched.ownerAppCode(),
                        dispatched.revision(),
                        result);
            } catch (RuntimeException exception) {
                String safe = DiagnosticRedaction.redact(exception.toString());
                try {
                    String failure = "{\"transport\":\"none\",\"error\":" + jsonString(safe) + "}";
                    devices.markCommandFailed(
                            dispatched.commandId(),
                            dispatched.ownerAppCode(),
                            dispatched.revision(),
                            failure);
                } catch (RuntimeException markFailure) {
                    exception.addSuppressed(markFailure);
                }
                LOGGER.warn(
                        "Device command delivery failed for {}: {}", dispatched.commandId(), safe);
            }
        }
    }

    private void failTimedOutDispatched() {
        OffsetDateTime cutoff =
                OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(dispatchTimeoutSeconds);
        for (DeviceAccess.Command stale : devices.listDispatchedOlderThan(cutoff, batchSize)) {
            try {
                String failure =
                        "{\"transport\":\"none\",\"error\":\"TIMED_OUT\","
                                + "\"dispatchTimeoutSeconds\":"
                                + dispatchTimeoutSeconds
                                + "}";
                devices.markCommandFailed(
                        stale.commandId(), stale.ownerAppCode(), stale.revision(), failure);
            } catch (RuntimeException exception) {
                LOGGER.warn(
                        "Device command timeout fail failed for {}: {}",
                        stale.commandId(),
                        DiagnosticRedaction.redact(exception.toString()));
            }
        }
    }

    @PreDestroy
    public void stop() {
        executor.shutdownNow();
    }

    private static String jsonString(String value) {
        if (value == null) return "\"unknown\"";
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    @Override
    public java.util.Collection<java.util.concurrent.ExecutorService> executors() {
        return java.util.List.of(executor);
    }
}
