package io.framework.core.authorization.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.framework.api.security.AuthenticatedContext;
import io.framework.core.authorization.PlatformAdministratorGuard;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class AuthorizationDecisionAuditServiceTest {
    @Mock AuthorizationDecisionAuditRepository audits;
    @Mock PlatformAdministratorGuard administratorGuard;

    @Test
    void ordinaryHumanReadsOnlyItsOwnScope() {
        var service = new AuthorizationDecisionAuditService(audits, administratorGuard);
        UUID humanId = UUID.randomUUID();
        var filter = AuthorizationDecisionAuditRepository.AuditFilter.none();
        var context = new AuthenticatedContext(null, null, humanId, Map.of());
        var page =
                new AuthorizationDecisionAuditRepository.AuditPage(java.util.List.of(), 0, 20, 0);
        when(administratorGuard.isHumanAdministrator(context)).thenReturn(false);
        when(audits.findForHuman(humanId, filter, 0, 20)).thenReturn(page);

        assertThat(service.readHuman(filter, 0, 20, context)).isSameAs(page);
        verify(audits).findForHuman(humanId, filter, 0, 20);
        verify(audits, never()).findAllForPlatformAdministrator(any(), anyInt(), anyInt());
    }

    @Test
    void platformAdministratorUsesFullPlatformScopeOnlyAfterGuardApproval() {
        var service = new AuthorizationDecisionAuditService(audits, administratorGuard);
        var context = new AuthenticatedContext(null, null, UUID.randomUUID(), Map.of());
        var filter = AuthorizationDecisionAuditRepository.AuditFilter.none();
        var page =
                new AuthorizationDecisionAuditRepository.AuditPage(java.util.List.of(), 0, 20, 7);
        when(administratorGuard.isHumanAdministrator(context)).thenReturn(true);
        when(audits.findAllForPlatformAdministrator(filter, 0, 20)).thenReturn(page);

        assertThat(service.readHuman(filter, 0, 20, context)).isSameAs(page);
        verify(audits).findAllForPlatformAdministrator(filter, 0, 20);
        verify(audits, never()).findForHuman(any(), any(), anyInt(), anyInt());
    }

    @Test
    void appIdentityIsDerivedFromValidatedServiceContext() {
        var service = new AuthorizationDecisionAuditService(audits, administratorGuard);
        UUID appId = UUID.randomUUID();
        var context =
                new AuthenticatedContext(
                        "client",
                        UUID.randomUUID(),
                        null,
                        Map.of(
                                "appNodeId",
                                appId.toString(),
                                "instanceNodeId",
                                UUID.randomUUID().toString()));
        var filter = AuthorizationDecisionAuditRepository.AuditFilter.none();
        var page =
                new AuthorizationDecisionAuditRepository.AuditPage(java.util.List.of(), 0, 20, 1);
        when(audits.findForApp(appId, filter, 0, 20)).thenReturn(page);

        assertThat(service.readApp(filter, 0, 20, context)).isSameAs(page);
        verify(audits).findForApp(appId, filter, 0, 20);
    }

    @Test
    void rejectsMixedOrIncompleteContextsInsteadOfFallingBackToAnUnscopedQuery() {
        var service = new AuthorizationDecisionAuditService(audits, administratorGuard);
        var filter = AuthorizationDecisionAuditRepository.AuditFilter.none();
        var dual =
                new AuthenticatedContext(
                        "client",
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        Map.of("appNodeId", UUID.randomUUID().toString()));
        var missingApp = new AuthenticatedContext("client", UUID.randomUUID(), null, Map.of());
        var malformedApp =
                new AuthenticatedContext(
                        "client", UUID.randomUUID(), null, Map.of("appNodeId", "not-a-uuid"));

        assertThatThrownBy(() -> service.readHuman(filter, 0, 20, dual))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.readApp(filter, 0, 20, dual))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.readApp(filter, 0, 20, missingApp))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.readApp(filter, 0, 20, malformedApp))
                .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(audits);
    }
}
