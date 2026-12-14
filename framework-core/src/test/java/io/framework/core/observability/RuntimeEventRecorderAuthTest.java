package io.framework.core.observability;

import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RuntimeEventRecorderAuthTest {
    private final DSLContext dsl = mock(DSLContext.class);
    private final RuntimeEventRecorder recorder = new RuntimeEventRecorder(dsl);

    @Test
    void recordAuthEventPersistsNonSensitiveLifecycleFields() {
        UUID correlationId = UUID.randomUUID();
        UUID humanId = UUID.randomUUID();
        when(dsl.execute(anyString(), any(), any(), any(), any(), any(), any(), any(), any(),
            any(), any(), any(), any(), any())).thenReturn(1);

        recorder.recordAuthEvent(correlationId, "OAUTH", "OAUTH_CONSENT",
            RuntimeEventRecorder.Outcome.SUCCEEDED, "CONSENT_APPROVED", humanId, null, null,
            "OAuth consent approved");

        verify(dsl).execute(contains("INSERT INTO fw_runtime_event"),
            any(), any(), eq("AUTH_LIFECYCLE"), eq("INFO"), eq(correlationId),
            eq("OAUTH"), eq("OAUTH_CONSENT"), eq("SUCCEEDED"), eq("CONSENT_APPROVED"),
            isNull(), eq(humanId), isNull(), eq("OAuth consent approved"));
    }

    @Test
    void recordAuthEventIgnoresMissingCorrelationWithoutThrowing() {
        recorder.recordAuthEvent(null, "AUTH", "HUMAN_LOGIN",
            RuntimeEventRecorder.Outcome.REJECTED, "LOGIN_FAILED", null, null, 401,
            "Browser login rejected");
        verifyNoInteractions(dsl);
    }
}
