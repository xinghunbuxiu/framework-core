package io.framework.core.gate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.auth.internal.human.DelegatedHumanAssertionService;
import io.framework.auth.internal.human.HumanTokenService;
import io.framework.auth.internal.service.ServiceTokenService;
import io.framework.core.authorization.FrameworkActionAuthorization;
import io.framework.core.observability.RuntimeEventRecorder;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class DelegatedHumanGateSecurityTest {
    private final ServiceTokenService serviceTokens = mock(ServiceTokenService.class);
    private final HumanTokenService humanTokens = mock(HumanTokenService.class);
    private final DelegatedHumanAssertionService delegatedAssertions =
            mock(DelegatedHumanAssertionService.class);
    private final AuthPolicyRegistry policies = mock(AuthPolicyRegistry.class);
    private final FrameworkActionAuthorization authorization =
            mock(FrameworkActionAuthorization.class);
    private final RuntimeEventRecorder events = mock(RuntimeEventRecorder.class);
    private final RelationBasedInvocationSecurity security =
            new RelationBasedInvocationSecurity(
                    serviceTokens,
                    humanTokens,
                    delegatedAssertions,
                    policies,
                    authorization,
                    events);
    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID nodeId = UUID.randomUUID();
    private final UUID serviceNodeId = UUID.randomUUID();
    private final UUID humanNodeId = UUID.randomUUID();
    private final AuthenticatedContext service =
            new AuthenticatedContext(
                    "mcp-service",
                    serviceNodeId,
                    null,
                    Map.of("appNodeId", UUID.randomUUID().toString()));
    private final AuthenticatedContext human =
            new AuthenticatedContext(
                    null, null, humanNodeId, Map.of("sessionId", UUID.randomUUID().toString()));

    @Test
    void acceptsDelegatedAssertionOnlyForDualPrincipalAction() {
        var entry = entry(NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED);
        when(policies.find(entry.action()))
                .thenReturn(
                        policy(
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED));
        when(serviceTokens.validate("Bearer service")).thenReturn(service);
        when(delegatedAssertions.consume("Bearer delegated", service)).thenReturn(human);

        var result =
                security.authenticateAndAuthorize(
                        entry, request("Bearer service", null, "Bearer delegated"));

        assertThat(result.clientId()).isEqualTo("mcp-service");
        assertThat(result.serviceNodeId()).isEqualTo(serviceNodeId);
        assertThat(result.humanNodeId()).isEqualTo(humanNodeId);
        verify(delegatedAssertions).consume("Bearer delegated", service);
        verifyNoInteractions(humanTokens);
    }

    @Test
    void preservesOrdinaryHumanCredentialPath() {
        var entry = entry(NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED);
        when(policies.find(entry.action()))
                .thenReturn(
                        policy(
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED));
        when(serviceTokens.validate("Bearer service")).thenReturn(service);
        when(humanTokens.validate("Bearer human")).thenReturn(human);

        var result =
                security.authenticateAndAuthorize(
                        entry, request("Bearer service", "Bearer human", null));

        assertThat(result.humanNodeId()).isEqualTo(humanNodeId);
        verify(humanTokens).validate("Bearer human");
        verifyNoInteractions(delegatedAssertions);
    }

    @Test
    void rejectsBothHumanCredentialHeadersBeforeTokenValidation() {
        var entry = entry(NodeManifest.Requirement.REQUIRED, NodeManifest.Requirement.REQUIRED);
        when(policies.find(entry.action()))
                .thenReturn(
                        policy(
                                NodeManifest.Requirement.REQUIRED,
                                NodeManifest.Requirement.REQUIRED));

        assertUnauthorized(
                () ->
                        security.authenticateAndAuthorize(
                                entry,
                                request("Bearer service", "Bearer human", "Bearer delegated")));
        verifyNoInteractions(serviceTokens, humanTokens, delegatedAssertions);
    }

    @Test
    void acceptsDelegationForHumanOnlyActionWithoutPromotingTransportService() {
        var entry = entry(NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED);
        when(policies.find(entry.action()))
                .thenReturn(
                        policy(
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED));
        when(serviceTokens.validate("Bearer service")).thenReturn(service);
        when(delegatedAssertions.consume("Bearer delegated", service)).thenReturn(human);

        var result =
                security.authenticateAndAuthorize(
                        entry, request("Bearer service", null, "Bearer delegated"));

        assertThat(result.clientId()).isNull();
        assertThat(result.serviceNodeId()).isNull();
        assertThat(result.humanNodeId()).isEqualTo(humanNodeId);
        verify(delegatedAssertions).consume("Bearer delegated", service);
        verifyNoInteractions(humanTokens);
    }

    @Test
    void rejectsDelegationWithoutItsBoundTransportService() {
        var entry = entry(NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED);
        when(policies.find(entry.action()))
                .thenReturn(
                        policy(
                                NodeManifest.Requirement.NOT_REQUIRED,
                                NodeManifest.Requirement.REQUIRED));

        assertUnauthorized(
                () ->
                        security.authenticateAndAuthorize(
                                entry, request(null, null, "Bearer delegated")));
        verifyNoInteractions(serviceTokens, humanTokens, delegatedAssertions);
    }

    private NodeManifest.Entry entry(
            NodeManifest.Requirement serviceRequirement,
            NodeManifest.Requirement humanRequirement) {
        var schema = mapper.createObjectNode().put("type", "object");
        return new NodeManifest.Entry(
                "test.delegated.action",
                NodeManifest.Exposure.EXTERNAL,
                serviceRequirement,
                humanRequirement,
                NodeManifest.Requirement.NOT_REQUIRED,
                schema,
                schema);
    }

    private AuthPolicyRegistry.Policy policy(
            NodeManifest.Requirement serviceRequirement,
            NodeManifest.Requirement humanRequirement) {
        return new AuthPolicyRegistry.Policy(
                nodeId,
                serviceRequirement,
                humanRequirement,
                NodeManifest.Requirement.NOT_REQUIRED);
    }

    private InvocationRequest request(
            String serviceToken, String humanToken, String delegatedToken) {
        return new InvocationRequest(
                "test.delegated.action",
                mapper.createObjectNode(),
                serviceToken,
                humanToken,
                delegatedToken,
                UUID.randomUUID());
    }

    private void assertUnauthorized(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception ->
                                assertThat(((ResponseStatusException) exception).getStatusCode())
                                        .isEqualTo(HttpStatus.UNAUTHORIZED));
    }
}
