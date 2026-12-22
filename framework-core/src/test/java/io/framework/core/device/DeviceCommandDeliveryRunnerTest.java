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
        when(devices.listAcceptedCommands(50)).thenReturn(List.of(accepted));
        when(transport.deliver(accepted)).thenReturn("{\"transport\":\"local\",\"acked\":true}");
        when(devices.markCommandCompleted(anyString(), anyLong(), anyString())).thenReturn(accepted);

        DeviceCommandDeliveryRunner runner =
            new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50);
        runner.drainOnce();

        verify(transport).deliver(accepted);
        verify(devices).markCommandCompleted(eq("cmd_1"), eq(1L), anyString());
        verify(devices, never()).markCommandFailed(anyString(), anyLong(), anyString());
    }

    @Test
    void skipsDrainWhenOwnerPluginInactive() {
        DeviceRegistryService devices = mock(DeviceRegistryService.class);
        LocalDeviceTransport transport = mock(LocalDeviceTransport.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.device")).thenReturn(false);
        DeviceCommandDeliveryRunner runner =
            new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50);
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
        when(devices.listAcceptedCommands(50)).thenReturn(List.of(accepted));
        when(transport.deliver(accepted)).thenThrow(new RuntimeException("BLOCKED"));
        when(devices.markCommandFailed(anyString(), anyLong(), anyString())).thenReturn(accepted);

        DeviceCommandDeliveryRunner runner =
            new DeviceCommandDeliveryRunner(devices, transport, lifecycle, 200, 50);
        runner.drainOnce();

        verify(devices).markCommandFailed(eq("cmd_2"), eq(2L), anyString());
        verify(devices, never()).markCommandCompleted(anyString(), anyLong(), anyString());
    }
}
