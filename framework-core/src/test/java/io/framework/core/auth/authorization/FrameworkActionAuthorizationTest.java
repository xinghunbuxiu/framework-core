package io.framework.core.auth.authorization;

import io.framework.api.security.AuthenticatedContext;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.isNull;

import io.framework.core.auth.audit.AuthorizationDecisionAuditRepository;
@ExtendWith(MockitoExtension.class)
class FrameworkActionAuthorizationTest {
    @Mock DSLContext dsl;
    @Mock Record humanGrantRow;
    @Mock Record appGrantRow;
    @Mock AuthorizationDecisionAuditRepository audit;
    @Mock AppManifestAuthorization manifests;

    private FrameworkActionAuthorization authorization() {
        return new FrameworkActionAuthorization(dsl, Clock.systemUTC(), audit, manifests);
    }

    @Test
    void acceptsHumanOnlyActionWhenExactRoleGrantExists() {
        when(dsl.fetchOne(anyString(), any(Object[].class))).thenReturn(humanGrantRow);
        when(humanGrantRow.get("allowed", Boolean.class)).thenReturn(true);

        authorization().authorize(UUID.randomUUID(), "profile.read",
            new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of()), false, true);

        verify(dsl).fetchOne(anyString(), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), any(), eq("ALLOW"),
            eq("ACTION_GRANTS_MATCHED"), any(), isNull());
    }

    @Test
    void acceptsAppOnlyActionWhenApprovedRequestAndExactGrantExist() {
        when(dsl.fetchOne(anyString(), any(Object[].class))).thenReturn(appGrantRow);
        when(appGrantRow.get("allowed", Boolean.class)).thenReturn(true);
        UUID appNodeId = UUID.randomUUID();
        var context = new AuthenticatedContext("client", UUID.randomUUID(), null,
            Map.of("appNodeId", appNodeId.toString()));
        when(manifests.requireCurrentDeclaration(appNodeId, "profile.read")).thenReturn(
            new io.framework.api.app.AppManifestSnapshot(appNodeId, "1",
                java.util.Set.of("profile.read"), "a".repeat(64)));

        authorization().authorize(UUID.randomUUID(), "profile.read", context, true, false);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object[]> parameters = ArgumentCaptor.forClass(Object[].class);
        verify(dsl).fetchOne(sql.capture(), parameters.capture());
        assertThat(sql.getValue())
            .contains("request_relation.attributes->>'manifestVersion'=?")
            .contains("request_relation.attributes->>'manifestHash'=?");
        assertThat(java.util.Arrays.asList(parameters.getValue()))
            .contains("1", "a".repeat(64));
        verify(audit).append(any(), eq("profile.read"), eq(context), eq("ALLOW"),
            eq("ACTION_GRANTS_MATCHED"), any(), isNull());
    }

    @Test
    void appGrantCannotSubstituteForMissingHumanGrant() {
        when(dsl.fetchOne(anyString(), any(Object[].class))).thenReturn(humanGrantRow);
        when(humanGrantRow.get("allowed", Boolean.class)).thenReturn(false);
        var context = new AuthenticatedContext("client", UUID.randomUUID(), UUID.randomUUID(),
            Map.of("appNodeId", UUID.randomUUID().toString()));

        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(),
            "profile.read", context, true, true))
            .isInstanceOf(ResponseStatusException.class);

        verify(dsl).fetchOne(anyString(), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), eq(context), eq("DENY"),
            eq("HUMAN_ACTION_GRANT_MISSING"), any(), isNull());
    }

    @Test
    void humanGrantCannotSubstituteForMissingAppApproval() {
        when(dsl.fetchOne(anyString(), any(Object[].class))).thenReturn(humanGrantRow, appGrantRow);
        when(humanGrantRow.get("allowed", Boolean.class)).thenReturn(true);
        when(appGrantRow.get("allowed", Boolean.class)).thenReturn(false);
        UUID appNodeId = UUID.randomUUID();
        var context = new AuthenticatedContext("client", UUID.randomUUID(), UUID.randomUUID(),
            Map.of("appNodeId", appNodeId.toString()));
        when(manifests.requireCurrentDeclaration(appNodeId, "profile.read")).thenReturn(
            new io.framework.api.app.AppManifestSnapshot(appNodeId, "1",
                java.util.Set.of("profile.read"), "a".repeat(64)));

        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(),
            "profile.read", context, true, true))
            .isInstanceOf(ResponseStatusException.class);

        verify(dsl, times(2)).fetchOne(anyString(), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), eq(context), eq("DENY"),
            eq("APP_ACTION_GRANT_MISSING"), any(), isNull());
    }

    @Test
    void rejectsAuthorizationWithoutAnyRequiredPrincipal() {
        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(),
            "profile.read", new AuthenticatedContext(null, null, null, Map.of()), false, false))
            .isInstanceOf(ResponseStatusException.class);

        verify(dsl, never()).fetchOne(anyString(), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), any(), eq("DENY"),
            eq("NO_REQUIRED_PRINCIPAL"), any(), isNull());
    }

    @Test
    void rejectsMalformedAppIdentityWithoutQueryingGrantRelations() {
        var context = new AuthenticatedContext("client", UUID.randomUUID(), null,
            Map.of("appNodeId", "not-a-uuid"));

        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(),
            "profile.read", context, true, false))
            .isInstanceOf(ResponseStatusException.class);

        verify(dsl, never()).fetchOne(anyString(), any(Object[].class));
        verify(audit).append(any(), eq("profile.read"), eq(context), eq("DENY"),
            eq("APP_IDENTITY_MISSING"), any(), isNull());
    }

    @Test
    void auditFailurePreventsAuthorizationSuccess() {
        when(dsl.fetchOne(anyString(), any(Object[].class))).thenReturn(humanGrantRow);
        when(humanGrantRow.get("allowed", Boolean.class)).thenReturn(true);
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("audit unavailable"))
            .when(audit).append(any(), anyString(), any(), anyString(), anyString(), any(), isNull());

        var context = new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of());

        assertThatThrownBy(() -> authorization().authorize(UUID.randomUUID(), "profile.read",
            context, false, true))
            .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
    }
}
