package io.framework.core.auth;

import io.framework.api.security.AuthenticatedContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class FrameworkActionAuthorizationTest {
    @Mock JdbcTemplate jdbc;
    @Mock AuthorizationDecisionAuditRepository audit;

    private FrameworkActionAuthorization authorization() {
        return new FrameworkActionAuthorization(jdbc, Clock.systemUTC(), audit);
    }

    @Test
    void acceptsHumanOnlyActionWhenExactRoleGrantExists() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(true);

        authorization().authorize(UUID.randomUUID(), "profile.read",
            new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of()), false, true);

        verify(jdbc).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), any(), eq("ALLOW"),
            eq("ACTION_GRANTS_MATCHED"), any());
    }

    @Test
    void acceptsAppOnlyActionWhenApprovedRequestAndExactGrantExist() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(true);
        var context = new AuthenticatedContext("client", UUID.randomUUID(), null,
            Map.of("appNodeId", UUID.randomUUID().toString()));

        authorization().authorize(UUID.randomUUID(), "profile.read", context, true, false);

        verify(jdbc).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), eq(context), eq("ALLOW"),
            eq("ACTION_GRANTS_MATCHED"), any());
    }

    @Test
    void appGrantCannotSubstituteForMissingHumanGrant() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class)))
            .thenReturn(false);

        var context = new AuthenticatedContext("client", UUID.randomUUID(), UUID.randomUUID(),
            Map.of("appNodeId", UUID.randomUUID().toString()));

        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(),
            "profile.read", context, true, true))
            .isInstanceOf(ResponseStatusException.class);

        verify(jdbc).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), eq(context), eq("DENY"),
            eq("HUMAN_ACTION_GRANT_MISSING"), any());
    }

    @Test
    void humanGrantCannotSubstituteForMissingAppApproval() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class)))
            .thenReturn(true, false);

        var context = new AuthenticatedContext("client", UUID.randomUUID(), UUID.randomUUID(),
            Map.of("appNodeId", UUID.randomUUID().toString()));

        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(),
            "profile.read", context, true, true))
            .isInstanceOf(ResponseStatusException.class);

        verify(jdbc, times(2)).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), eq(context), eq("DENY"),
            eq("APP_ACTION_GRANT_MISSING"), any());
    }

    @Test
    void rejectsAuthorizationWithoutAnyRequiredPrincipal() {
        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(),
            "profile.read", new AuthenticatedContext(null, null, null, Map.of()), false, false))
            .isInstanceOf(ResponseStatusException.class);

        verify(jdbc, never()).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), any(), eq("DENY"),
            eq("NO_REQUIRED_PRINCIPAL"), any());
    }

    @Test
    void rejectsMalformedAppIdentityWithoutQueryingGrantRelations() {
        var context = new AuthenticatedContext("client", UUID.randomUUID(), null,
            Map.of("appNodeId", "not-a-uuid"));

        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(),
            "profile.read", context, true, false))
            .isInstanceOf(ResponseStatusException.class);

        verify(jdbc, never()).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), eq(context), eq("DENY"),
            eq("APP_ACTION_GRANT_MISSING"), any());
    }

    @Test
    void auditFailurePreventsAuthorizationSuccess() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(true);
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("audit unavailable"))
            .when(audit).append(any(), anyString(), any(), anyString(), anyString(), any());

        var context = new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of());

        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(), "profile.read",
            context, false, true))
            .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
    }
}
