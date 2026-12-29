package io.framework.core.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.audit.AuthorizationDecision;
import io.framework.core.authorization.audit.AuthorizationDecisionAuditRepository;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Select;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class FrameworkActionAuthorizationTest {
    @Mock DSLContext dsl;
    @Mock AuthorizationDecisionAuditRepository audit;
    @Mock AppManifestAuthorization manifests;

    private FrameworkActionAuthorization authorization() {
        return new FrameworkActionAuthorization(dsl, Clock.systemUTC(), audit, manifests);
    }

    @Test
    void acceptsHumanOnlyActionWhenExactRoleGrantExists() {
        when(dsl.fetchExists(any(Select.class))).thenReturn(true);

        authorization()
                .authorize(
                        UUID.randomUUID(),
                        "profile.read",
                        new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of()),
                        false,
                        true);

        verify(dsl).fetchExists(any(Select.class));
        verify(audit)
                .append(
                        any(),
                        eq("profile.read"),
                        any(),
                        eq(AuthorizationDecision.ALLOW.code()),
                        eq("ACTION_GRANTS_MATCHED"),
                        any(),
                        isNull());
    }

    @Test
    void acceptsAppOnlyActionWhenApprovedRequestAndExactGrantExist() {
        when(dsl.fetchExists(any(Select.class))).thenReturn(true);
        UUID appNodeId = UUID.randomUUID();
        var context =
                new AuthenticatedContext(
                        "client",
                        UUID.randomUUID(),
                        null,
                        Map.of("appNodeId", appNodeId.toString()));
        when(manifests.requireCurrentDeclaration(appNodeId, "profile.read"))
                .thenReturn(
                        new io.framework.api.app.AppManifestSnapshot(
                                appNodeId, "1", java.util.Set.of("profile.read"), "a".repeat(64)));

        authorization().authorize(UUID.randomUUID(), "profile.read", context, true, false);

        ArgumentCaptor<Select> query = ArgumentCaptor.forClass(Select.class);
        verify(dsl).fetchExists(query.capture());
        String sql = query.getValue().toString();
        assertThat(sql)
                .contains("manifestVersion")
                .contains("manifestHash")
                .contains("1")
                .contains("a".repeat(64));
        verify(audit)
                .append(
                        any(),
                        eq("profile.read"),
                        eq(context),
                        eq(AuthorizationDecision.ALLOW.code()),
                        eq("ACTION_GRANTS_MATCHED"),
                        any(),
                        isNull());
    }

    @Test
    void appGrantCannotSubstituteForMissingHumanGrant() {
        when(dsl.fetchExists(any(Select.class))).thenReturn(false);
        var context =
                new AuthenticatedContext(
                        "client",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Map.of("appNodeId", UUID.randomUUID().toString()));

        assertThatThrownBy(
                        () ->
                                authorization()
                                        .authorize(
                                                UUID.randomUUID(),
                                                "profile.read",
                                                context,
                                                true,
                                                true))
                .isInstanceOf(ResponseStatusException.class);

        verify(dsl).fetchExists(any(Select.class));
        verify(audit)
                .append(
                        any(),
                        eq("profile.read"),
                        eq(context),
                        eq(AuthorizationDecision.DENY.code()),
                        eq("HUMAN_ACTION_GRANT_MISSING"),
                        any(),
                        isNull());
    }

    @Test
    void humanGrantCannotSubstituteForMissingAppApproval() {
        when(dsl.fetchExists(any(Select.class))).thenReturn(true, false);
        UUID appNodeId = UUID.randomUUID();
        var context =
                new AuthenticatedContext(
                        "client",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Map.of("appNodeId", appNodeId.toString()));
        when(manifests.requireCurrentDeclaration(appNodeId, "profile.read"))
                .thenReturn(
                        new io.framework.api.app.AppManifestSnapshot(
                                appNodeId, "1", java.util.Set.of("profile.read"), "a".repeat(64)));

        assertThatThrownBy(
                        () ->
                                authorization()
                                        .authorize(
                                                UUID.randomUUID(),
                                                "profile.read",
                                                context,
                                                true,
                                                true))
                .isInstanceOf(ResponseStatusException.class);

        verify(dsl, times(2)).fetchExists(any(Select.class));
        verify(audit)
                .append(
                        any(),
                        eq("profile.read"),
                        eq(context),
                        eq(AuthorizationDecision.DENY.code()),
                        eq("APP_ACTION_GRANT_MISSING"),
                        any(),
                        isNull());
    }

    @Test
    void rejectsAuthorizationWithoutAnyRequiredPrincipal() {
        assertThatThrownBy(
                        () ->
                                authorization()
                                        .authorize(
                                                UUID.randomUUID(),
                                                "profile.read",
                                                new AuthenticatedContext(
                                                        null, null, null, Map.of()),
                                                false,
                                                false))
                .isInstanceOf(ResponseStatusException.class);

        verify(dsl, never()).fetchExists(any(Select.class));
        verify(audit)
                .append(
                        any(),
                        eq("profile.read"),
                        any(),
                        eq(AuthorizationDecision.DENY.code()),
                        eq("NO_REQUIRED_PRINCIPAL"),
                        any(),
                        isNull());
    }

    @Test
    void rejectsMalformedAppIdentityWithoutQueryingGrantRelations() {
        var context =
                new AuthenticatedContext(
                        "client", UUID.randomUUID(), null, Map.of("appNodeId", "not-a-uuid"));

        assertThatThrownBy(
                        () ->
                                authorization()
                                        .authorize(
                                                UUID.randomUUID(),
                                                "profile.read",
                                                context,
                                                true,
                                                false))
                .isInstanceOf(ResponseStatusException.class);

        verify(dsl, never()).fetchExists(any(Select.class));
        verify(audit)
                .append(
                        any(),
                        eq("profile.read"),
                        eq(context),
                        eq(AuthorizationDecision.DENY.code()),
                        eq("APP_IDENTITY_MISSING"),
                        any(),
                        isNull());
    }

    @Test
    void auditFailurePreventsAuthorizationSuccess() {
        when(dsl.fetchExists(any(Select.class))).thenReturn(true);
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("audit unavailable"))
                .when(audit)
                .append(any(), anyString(), any(), anyString(), anyString(), any(), isNull());

        var context = new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of());

        assertThatThrownBy(
                        () ->
                                authorization()
                                        .authorize(
                                                UUID.randomUUID(),
                                                "profile.read",
                                                context,
                                                false,
                                                true))
                .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);
    }
}
