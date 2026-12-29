package io.framework.core.observability;

import static io.framework.core.jooq.Tables.FW_RUNTIME_EVENT;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.security.AuthenticationEvents;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Table;
import org.junit.jupiter.api.Test;

class RuntimeEventRecorderAuthTest {
    private final DSLContext dsl = mock(DSLContext.class, RETURNS_DEEP_STUBS);
    private final RuntimeEventRecorder recorder = new RuntimeEventRecorder(dsl);

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void recordAuthEventPersistsNonSensitiveLifecycleFields() {
        UUID correlationId = UUID.randomUUID();
        UUID humanId = UUID.randomUUID();
        when(dsl.insertInto(any(Table.class))
                        .columns(any(org.jooq.Field[].class))
                        .values(
                                any(), any(), any(), any(), any(), any(), any(), any(), any(),
                                any(), any(), any(), any(), any())
                        .execute())
                .thenReturn(1);

        recorder.recordAuthEvent(
                correlationId,
                "OAUTH",
                "OAUTH_CONSENT",
                AuthenticationEvents.Outcome.SUCCEEDED,
                "CONSENT_APPROVED",
                humanId,
                null,
                null);

        verify(dsl).insertInto(FW_RUNTIME_EVENT);
    }

    @Test
    void recordAuthEventPersistsWithoutCorrelationId() {
        recorder.recordAuthEvent(
                null,
                "AUTH",
                "HUMAN_LOGIN",
                AuthenticationEvents.Outcome.REJECTED,
                "LOGIN_FAILED",
                null,
                null,
                401);
        verify(dsl).insertInto(FW_RUNTIME_EVENT);
    }
}
