package io.framework.core.storage;

import io.framework.core.plugin.ExclusiveHostStoreSpiLifecycle;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StoragePendingPurgeRunnerTest {

    @Test
    void purgesWhenOwnerPluginActive() {
        StorageObjectService objects = mock(StorageObjectService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.storage")).thenReturn(true);
        when(objects.purgeExpiredPending(null)).thenReturn(2);

        StoragePendingPurgeRunner runner = new StoragePendingPurgeRunner(objects, lifecycle, 1000);
        runner.drainOnce();

        verify(objects).purgeExpiredPending(isNull());
    }

    @Test
    void skipsWhenOwnerPluginInactive() {
        StorageObjectService objects = mock(StorageObjectService.class);
        ExclusiveHostStoreSpiLifecycle lifecycle = mock(ExclusiveHostStoreSpiLifecycle.class);
        when(lifecycle.isRegisteredForOwner("io.framework.storage")).thenReturn(false);

        StoragePendingPurgeRunner runner = new StoragePendingPurgeRunner(objects, lifecycle, 1000);
        runner.drainOnce();

        verify(objects, never()).purgeExpiredPending(isNull());
    }
}
