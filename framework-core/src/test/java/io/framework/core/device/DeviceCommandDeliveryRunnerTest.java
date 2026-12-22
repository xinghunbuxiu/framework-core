package io.framework.core.device;

import io.framework.api.device.DeviceAccess;
import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeviceCommandDeliveryRunnerTest {

    @Test
    void deliversAndMarksCompletedWhenOwnerPluginActive() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        LocalDeviceTransport transport = mock(LocalDeviceTransport.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.device")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        DeviceAccess.Command accepted = new DeviceAccess.Command(
            "cmd_1", "dev.local", "PRINT", "{}", null, "ACCEPTED", 1L, now, now);
        DeviceAccess.Command dispatched = new DeviceAccess.Command(
            "cmd_1", "dev.local", "PRINT", "{}", null, "DISPATCHED", 2L, now, now);
        when(devices.listAcceptedCommands(50)).thenReturn(List.of(accepted));
        when(devices.markCommandDispatched("cmd_1", 1L)).thenReturn(dispatched);
        when(devices.listDispatchedOlderThan(any(), eq(50))).thenReturn(List.of());
        when(transport.deliver(dispatched)).thenReturn("{\"transport\":\"local\",\"acked\":true}");
        when(devices.markCommandCompleted(anyString(), anyLong(), anyString())).thenReturn(dispatched);

        DeviceCommandDeliveryRunner runner =
            new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50, 300);
        runner.drainOnce();

        verify(devices).markCommandDispatched("cmd_1", 1L);
        verify(transport).deliver(dispatched);
        verify(devices).markCommandCompleted(eq("cmd_1"), eq(2L), anyString());
        verify(devices, never()).markCommandFailed(anyString(), anyLong(), anyString());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        LocalDeviceTransport transport = mock(LocalDeviceTransport.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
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
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.device")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        DeviceAccess.Command accepted = new DeviceAccess.Command(
            "cmd_2", "dev.hw", "PRINT", "{}", null, "ACCEPTED", 2L, now, now);
        DeviceAccess.Command dispatched = new DeviceAccess.Command(
            "cmd_2", "dev.hw", "PRINT", "{}", null, "DISPATCHED", 3L, now, now);
        when(devices.listAcceptedCommands(50)).thenReturn(List.of(accepted));
        when(devices.markCommandDispatched("cmd_2", 2L)).thenReturn(dispatched);
        when(devices.listDispatchedOlderThan(any(), eq(50))).thenReturn(List.of());
        when(transport.deliver(dispatched)).thenThrow(new RuntimeException("BLOCKED"));
        when(devices.markCommandFailed(anyString(), anyLong(), anyString())).thenReturn(dispatched);

        DeviceCommandDeliveryRunner runner =
            new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50, 300);
        runner.drainOnce();

        verify(devices).markCommandFailed(eq("cmd_2"), eq(3L), anyString());
        verify(devices, never()).markCommandCompleted(anyString(), anyLong(), anyString());
    }

    @Test
    void failsTimedOutDispatchedCommands() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        LocalDeviceTransport transport = mock(LocalDeviceTransport.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.device")).thenReturn(true);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        DeviceAccess.Command stale = new DeviceAccess.Command(
            "cmd_stale", "dev.local", "PRINT", "{}", null, "DISPATCHED", 4L, now, now);
        when(devices.listAcceptedCommands(50)).thenReturn(List.of());
        when(devices.listDispatchedOlderThan(any(), eq(50))).thenReturn(List.of(stale));
        when(devices.markCommandFailed(anyString(), anyLong(), anyString())).thenReturn(stale);

        DeviceCommandDeliveryRunner runner =
            new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50, 300);
        runner.drainOnce();

        verify(devices).markCommandFailed(eq("cmd_stale"), eq(4L), anyString());
        verify(transport, never()).deliver(any());
    }
}
