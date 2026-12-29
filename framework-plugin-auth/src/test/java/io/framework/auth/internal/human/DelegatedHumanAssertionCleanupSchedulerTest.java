package io.framework.auth.internal.human;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class DelegatedHumanAssertionCleanupSchedulerTest {

    @Test
    void purgesWithRetentionCutoff() {
        DelegatedHumanAssertionService assertions = mock(DelegatedHumanAssertionService.class);
        when(assertions.purgeExpired(any(OffsetDateTime.class), eq(100))).thenReturn(3);
        DelegatedHumanAssertionCleanupScheduler scheduler =
                new DelegatedHumanAssertionCleanupScheduler(assertions, Duration.ofHours(24), 100);

        scheduler.purgeExpiredAssertions();

        verify(assertions).purgeExpired(any(OffsetDateTime.class), eq(100));
    }

    @Test
    void rejectsNonPositiveRetention() {
        DelegatedHumanAssertionService assertions = mock(DelegatedHumanAssertionService.class);
        assertThrows(
                IllegalArgumentException.class,
                () -> new DelegatedHumanAssertionCleanupScheduler(assertions, Duration.ZERO, 100));
        verify(assertions, never()).purgeExpired(any(), anyInt());
    }

    @Test
    void rejectsOversizedBatch() {
        DelegatedHumanAssertionService assertions = mock(DelegatedHumanAssertionService.class);
        IllegalArgumentException ex =
                assertThrows(
                        IllegalArgumentException.class,
                        () ->
                                new DelegatedHumanAssertionCleanupScheduler(
                                        assertions, Duration.ofHours(1), 0));
        assertTrue(ex.getMessage().contains("batch-size"));
    }
}
