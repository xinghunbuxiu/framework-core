package io.framework.device.internal;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.device.DeviceAccess;
import io.framework.api.plugin.PluginRuntimeAccess;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

class DeviceCommandDeliveryRunnerTest {

    private static final String OWNER = "demo.app";

    @Test
    void deliversAndMarksCompletedWhenOwnerPluginActive() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        LocalDeviceTransport transport = mock(LocalDeviceTransport.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.device")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        DeviceAccess.Command accepted =
                new DeviceAccess.Command(
                        "cmd_1", "dev.local", OWNER, "PRINT", "{}", null, "ACCEPTED", 1L, now, now);
        DeviceAccess.Command dispatched =
                new DeviceAccess.Command(
                        "cmd_1",
                        "dev.local",
                        OWNER,
                        "PRINT",
                        "{}",
                        null,
                        "DISPATCHED",
                        2L,
                        now,
                        now);
        when(devices.listAcceptedCommands(50)).thenReturn(List.of(accepted));
        when(devices.markCommandDispatched("cmd_1", OWNER, 1L)).thenReturn(dispatched);
        when(devices.listDispatchedOlderThan(any(), eq(50))).thenReturn(List.of());
        when(transport.deliver(dispatched)).thenReturn("{\"transport\":\"local\",\"acked\":true}");
        when(devices.markCommandCompleted(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(dispatched);

        DeviceCommandDeliveryRunner runner =
                new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50, 300);
        runner.drainOnce();

        verify(devices).markCommandDispatched("cmd_1", OWNER, 1L);
        verify(transport).deliver(dispatched);
        verify(devices).markCommandCompleted(eq("cmd_1"), eq(OWNER), eq(2L), anyString());
        verify(devices, never())
                .markCommandFailed(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        LocalDeviceTransport transport = mock(LocalDeviceTransport.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.device")).thenReturn(false);
        DeviceCommandDeliveryRunner runner =
                new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50, 300);
        runner.drainOnce();
        verify(devices, never()).listAcceptedCommands(50);
        verify(transport, never()).deliver(any());
    }

    @Test
    void marksFailedWhenTransportThrows() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        LocalDeviceTransport transport = mock(LocalDeviceTransport.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.device")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        DeviceAccess.Command accepted =
                new DeviceAccess.Command(
                        "cmd_2", "dev.hw", OWNER, "PRINT", "{}", null, "ACCEPTED", 2L, now, now);
        DeviceAccess.Command dispatched =
                new DeviceAccess.Command(
                        "cmd_2", "dev.hw", OWNER, "PRINT", "{}", null, "DISPATCHED", 3L, now, now);
        when(devices.listAcceptedCommands(50)).thenReturn(List.of(accepted));
        when(devices.markCommandDispatched("cmd_2", OWNER, 2L)).thenReturn(dispatched);
        when(devices.listDispatchedOlderThan(any(), eq(50))).thenReturn(List.of());
        when(transport.deliver(dispatched)).thenThrow(new RuntimeException("BLOCKED"));
        when(devices.markCommandFailed(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(dispatched);

        DeviceCommandDeliveryRunner runner =
                new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50, 300);
        runner.drainOnce();

        verify(devices).markCommandFailed(eq("cmd_2"), eq(OWNER), eq(3L), anyString());
        verify(devices, never())
                .markCommandCompleted(anyString(), anyString(), anyLong(), anyString());
    }

    @Test
    void failsTimedOutDispatchedCommands() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        LocalDeviceTransport transport = mock(LocalDeviceTransport.class);
        PluginRuntimeAccess lifecycle = mock(PluginRuntimeAccess.class);
        when(lifecycle.isRegisteredForOwner("io.framework.device")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        DeviceAccess.Command stale =
                new DeviceAccess.Command(
                        "cmd_stale",
                        "dev.local",
                        OWNER,
                        "PRINT",
                        "{}",
                        null,
                        "DISPATCHED",
                        4L,
                        now,
                        now);
        when(devices.listAcceptedCommands(50)).thenReturn(List.of());
        when(devices.listDispatchedOlderThan(any(), eq(50))).thenReturn(List.of(stale));
        when(devices.markCommandFailed(anyString(), anyString(), anyLong(), anyString()))
                .thenReturn(stale);

        DeviceCommandDeliveryRunner runner =
                new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50, 300);
        runner.drainOnce();

        verify(devices).markCommandFailed(eq("cmd_stale"), eq(OWNER), eq(4L), anyString());
        verify(transport, never()).deliver(any());
    }
}
