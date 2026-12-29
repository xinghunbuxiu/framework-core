package io.framework.core.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.node.NodeHandler;
import io.framework.api.node.NodeManifest;
import io.framework.api.security.AuthenticatedContext;
import io.framework.core.gate.GateRegistry;
import io.framework.core.node.AppAuthorizationRelationStore;
import io.framework.core.node.NodeAvailability;
import io.framework.core.node.NodeRelationDtos;
import io.framework.core.node.NodeRelationService;
import io.framework.core.node.NodeService;
import io.framework.core.node.RelationActorResolver;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class AppAuthorizationServiceTest {
    @Mock PlatformAdministratorGuard administratorGuard;
    @Mock AppAuthorizationRelationStore relations;
    @Mock AppAuthorizationReviewRepository reviews;
    @Mock GateRegistry gate;
    @Mock NodeAvailability nodes;
    @Mock NodeService nodeService;
    @Mock NodeRelationService nodeRelations;
    @Mock RelationActorResolver actorResolver;
    @Mock AppManifestAuthorization manifestAuthorization;

    private final ObjectMapper mapper = new ObjectMapper();
    private final UUID reviewerId = UUID.randomUUID();
    private final UUID appId = UUID.randomUUID();
    private final UUID targetId = UUID.randomUUID();
    private final UUID requestId = UUID.randomUUID();
    private final UUID grantId = UUID.randomUUID();

    private AppAuthorizationService service() {
        return new AppAuthorizationService(
                administratorGuard,
                relations,
                reviews,
                gate,
                nodes,
                nodeService,
                manifestAuthorization,
                nodeRelations,
                actorResolver,
                Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), ZoneOffset.UTC));
    }

    private AuthenticatedContext actor() {
        return new AuthenticatedContext(null, null, reviewerId, Map.of());
    }

    private NodeRelationDtos.RelationView request(String manifestVersion) {
        var attributes =
                mapper.createObjectNode()
                        .put("actionId", "documents.read")
                        .put("manifestVersion", manifestVersion)
                        .put("manifestHash", "a".repeat(64));
        return new NodeRelationDtos.RelationView(
                requestId,
                appId,
                "APP.REQUESTS_ACTION",
                targetId,
                appId,
                "ACTIVE",
                true,
                mapper.createObjectNode(),
                attributes,
                java.time.OffsetDateTime.parse("2026-12-10T11:00:00Z"),
                null,
                1,
                java.time.OffsetDateTime.parse("2026-12-10T11:00:00Z"),
                java.time.OffsetDateTime.parse("2026-12-10T11:00:00Z"));
    }

    private void arrangeValidRequest() {
        when(administratorGuard.requireHumanAdministrator(actor())).thenReturn(reviewerId);
        when(relations.findRequestForUpdate(requestId)).thenReturn(request("1"));
        when(reviews.find(requestId)).thenReturn(Optional.empty());
        when(manifestAuthorization.requireCurrentDeclaration(appId, "1", "documents.read"))
                .thenReturn(
                        new io.framework.api.app.AppManifestSnapshot(
                                appId, "1", java.util.Set.of("documents.read"), "a".repeat(64)));
        var declaration =
                new NodeManifest.Entry(
                        "documents.read",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        mapper.createObjectNode(),
                        mapper.createObjectNode());
        when(gate.find("documents.read"))
                .thenReturn(
                        new GateRegistry.RegisteredEntry(
                                targetId, "DOCUMENTS", declaration, (NodeHandler) null));
    }

    @Test
    void appRequestUsesAuthenticatedAppIdentityAndExactRegisteredTarget() {
        UUID serviceIdentityId = UUID.randomUUID();
        UUID instanceId = UUID.randomUUID();
        AuthenticatedContext appContext =
                new AuthenticatedContext(
                        "client-1",
                        serviceIdentityId,
                        null,
                        Map.of(
                                "appNodeId",
                                appId.toString(),
                                "instanceNodeId",
                                instanceId.toString()));
        when(actorResolver.resolve(appContext))
                .thenReturn(
                        new io.framework.core.node.RelationActorResolver.RelationActor(
                                "SERVICE", serviceIdentityId, appId, "client-1", instanceId));
        when(manifestAuthorization.requireCurrentDeclaration(appId, "1", "documents.read"))
                .thenReturn(
                        new io.framework.api.app.AppManifestSnapshot(
                                appId, "1", java.util.Set.of("documents.read"), "a".repeat(64)));
        var declaration =
                new NodeManifest.Entry(
                        "documents.read",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        mapper.createObjectNode(),
                        mapper.createObjectNode());
        when(gate.find("documents.read"))
                .thenReturn(
                        new GateRegistry.RegisteredEntry(
                                targetId, "DOCUMENTS", declaration, (NodeHandler) null));
        var created =
                new NodeRelationDtos.RelationView(
                        requestId,
                        appId,
                        "APP.REQUESTS_ACTION",
                        targetId,
                        appId,
                        "ACTIVE",
                        true,
                        mapper.createObjectNode(),
                        mapper.createObjectNode(),
                        null,
                        null,
                        1,
                        null,
                        null);
        when(nodeRelations.create(any(NodeRelationDtos.CreateRequest.class), eq(appContext)))
                .thenReturn(created);

        var result = service().submitRequest("documents.read", "1", appContext);

        assertThat(result).isSameAs(created);
        var request = org.mockito.ArgumentCaptor.forClass(NodeRelationDtos.CreateRequest.class);
        verify(nodeRelations).create(request.capture(), eq(appContext));
        assertThat(request.getValue().sourceNodeId()).isEqualTo(appId);
        assertThat(request.getValue().declaredByNodeId()).isEqualTo(appId);
        assertThat(request.getValue().targetNodeId()).isEqualTo(targetId);
        assertThat(request.getValue().relationType()).isEqualTo("APP.REQUESTS_ACTION");
        assertThat(request.getValue().attributes().path("actionId").asText())
                .isEqualTo("documents.read");
        assertThat(request.getValue().attributes().path("manifestVersion").asText()).isEqualTo("1");
        assertThat(request.getValue().attributes().path("manifestHash").asText())
                .isEqualTo("a".repeat(64));
    }

    @Test
    void approvalCreatesGrantAndDecisionInSameServiceTransaction() {
        arrangeValidRequest();
        when(relations.approve(eq(requestId), any(), eq(actor())))
                .thenReturn(
                        new NodeRelationDtos.RelationView(
                                grantId,
                                appId,
                                "APP.GRANTS_ACTION",
                                targetId,
                                UUID.randomUUID(),
                                "ACTIVE",
                                true,
                                mapper.createObjectNode(),
                                mapper.createObjectNode(),
                                null,
                                null,
                                1,
                                null,
                                null));

        var result =
                service()
                        .review(
                                requestId,
                                AppAuthorizationService.Decision.APPROVED,
                                "Approved after review",
                                actor());

        assertThat(result.decision()).isEqualTo(AppAuthorizationService.Decision.APPROVED);
        assertThat(result.grantRelationId()).isEqualTo(grantId);
        verify(reviews)
                .insert(
                        eq(requestId),
                        eq("APPROVED"),
                        eq(reviewerId),
                        eq("Approved after review"),
                        eq(grantId),
                        any());
    }

    @Test
    void rejectionRecordsDecisionWithoutCreatingGrant() {
        arrangeValidRequest();

        var result =
                service()
                        .review(
                                requestId,
                                AppAuthorizationService.Decision.REJECTED,
                                "Insufficient justification",
                                actor());

        assertThat(result.decision()).isEqualTo(AppAuthorizationService.Decision.REJECTED);
        assertThat(result.grantRelationId()).isNull();
        verify(relations, never()).approve(any(), any(), any());
        verify(relations).reject(eq(requestId), any(), eq(actor()));
        verify(reviews)
                .insert(
                        eq(requestId),
                        eq("REJECTED"),
                        eq(reviewerId),
                        eq("Insufficient justification"),
                        isNull(),
                        any());
    }

    @Test
    void revokesOnlyARecordedApprovedGrant() {
        when(administratorGuard.requireHumanAdministrator(actor())).thenReturn(reviewerId);
        when(reviews.findByGrantRelationId(grantId))
                .thenReturn(
                        Optional.of(
                                new AppAuthorizationReviewRepository.Review(
                                        requestId,
                                        "APPROVED",
                                        reviewerId,
                                        null,
                                        grantId,
                                        java.time.OffsetDateTime.now())));
        var revoked =
                new NodeRelationDtos.RelationView(
                        grantId,
                        appId,
                        "APP.GRANTS_ACTION",
                        targetId,
                        UUID.randomUUID(),
                        "REVOKED",
                        false,
                        mapper.createObjectNode(),
                        mapper.createObjectNode(),
                        null,
                        null,
                        2,
                        null,
                        null);
        when(relations.revokeGrant(grantId, 2L, actor())).thenReturn(revoked);

        var result = service().revokeGrant(grantId, 2L, actor());

        assertThat(result.status()).isEqualTo("REVOKED");
        verify(relations).revokeGrant(grantId, 2L, actor());
    }

    @Test
    void refusesGrantRevocationWithoutApprovedReviewProvenance() {
        when(administratorGuard.requireHumanAdministrator(actor())).thenReturn(reviewerId);
        when(reviews.findByGrantRelationId(grantId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service().revokeGrant(grantId, 1L, actor()))
                .isInstanceOf(ResponseStatusException.class);

        verify(relations, never()).revokeGrant(any(), anyLong(), any());
    }

    @Test
    void refusesRequestWhenManifestVersionIsNoLongerSupported() {
        when(administratorGuard.requireHumanAdministrator(actor())).thenReturn(reviewerId);
        when(relations.findRequestForUpdate(requestId)).thenReturn(request("unsupported"));
        when(reviews.find(requestId)).thenReturn(Optional.empty());
        when(manifestAuthorization.requireCurrentDeclaration(
                        appId, "unsupported", "documents.read"))
                .thenThrow(
                        new ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT));

        assertThatThrownBy(
                        () ->
                                service()
                                        .review(
                                                requestId,
                                                AppAuthorizationService.Decision.APPROVED,
                                                null,
                                                actor()))
                .isInstanceOf(ResponseStatusException.class);

        verify(relations, never()).approve(any(), any(), any());
        verify(reviews, never()).insert(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void refusesSecondDecisionForAlreadyReviewedRequest() {
        when(administratorGuard.requireHumanAdministrator(actor())).thenReturn(reviewerId);
        when(relations.findRequestForUpdate(requestId)).thenReturn(request("1"));
        when(reviews.find(requestId))
                .thenReturn(
                        Optional.of(
                                new AppAuthorizationReviewRepository.Review(
                                        requestId,
                                        "REJECTED",
                                        reviewerId,
                                        "No",
                                        null,
                                        java.time.OffsetDateTime.now())));

        assertThatThrownBy(
                        () ->
                                service()
                                        .review(
                                                requestId,
                                                AppAuthorizationService.Decision.APPROVED,
                                                null,
                                                actor()))
                .isInstanceOf(ResponseStatusException.class);

        verify(relations, never()).approve(any(), any(), any());
    }

    @Test
    void refusesRequestWhoseActionIsNowOwnedByAnotherNode() {
        arrangeValidRequest();
        var declaration =
                new NodeManifest.Entry(
                        "documents.read",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        mapper.createObjectNode(),
                        mapper.createObjectNode());
        when(gate.find("documents.read"))
                .thenReturn(
                        new GateRegistry.RegisteredEntry(
                                UUID.randomUUID(), "OTHER", declaration, (NodeHandler) null));

        assertThatThrownBy(
                        () ->
                                service()
                                        .review(
                                                requestId,
                                                AppAuthorizationService.Decision.APPROVED,
                                                null,
                                                actor()))
                .isInstanceOf(ResponseStatusException.class);

        verify(relations, never()).approve(any(), any(), any());
        verify(reviews, never()).insert(any(), anyString(), any(), any(), any(), any());
    }

    @Test
    void refusesRequestForInternalAction() {
        arrangeValidRequest();
        var declaration =
                new NodeManifest.Entry(
                        "documents.read",
                        NodeManifest.Exposure.INTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        mapper.createObjectNode(),
                        mapper.createObjectNode());
        when(gate.find("documents.read"))
                .thenReturn(
                        new GateRegistry.RegisteredEntry(
                                targetId, "DOCUMENTS", declaration, (NodeHandler) null));

        assertThatThrownBy(
                        () ->
                                service()
                                        .review(
                                                requestId,
                                                AppAuthorizationService.Decision.APPROVED,
                                                null,
                                                actor()))
                .isInstanceOf(ResponseStatusException.class);

        verify(relations, never()).approve(any(), any(), any());
    }

    @Test
    void refusesRequestWhenActionDoesNotRequireClientAuthentication() {
        arrangeValidRequest();
        var declaration =
                new NodeManifest.Entry(
                        "documents.read",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        mapper.createObjectNode(),
                        mapper.createObjectNode());
        when(gate.find("documents.read"))
                .thenReturn(
                        new GateRegistry.RegisteredEntry(
                                targetId, "DOCUMENTS", declaration, (NodeHandler) null));

        assertThatThrownBy(
                        () ->
                                service()
                                        .review(
                                                requestId,
                                                AppAuthorizationService.Decision.APPROVED,
                                                null,
                                                actor()))
                .isInstanceOf(ResponseStatusException.class);

        verify(relations, never()).approve(any(), any(), any());
    }

    @Test
    void submitPackRejectsUnknownAndIncompletePacksWithoutCreatingRequests() {
        UUID serviceIdentityId = UUID.randomUUID();
        UUID instanceId = UUID.randomUUID();
        AuthenticatedContext appContext =
                new AuthenticatedContext(
                        "client-1",
                        serviceIdentityId,
                        null,
                        Map.of(
                                "appNodeId",
                                appId.toString(),
                                "instanceNodeId",
                                instanceId.toString()));
        when(gate.externalEntries()).thenReturn(java.util.List.of());

        assertThatThrownBy(() -> service().submitPack("pack.unknown", "1", appContext))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode().value())
                .isEqualTo(404);

        assertThatThrownBy(() -> service().submitPack("pack.baseline", "1", appContext))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode().value())
                .isEqualTo(422);

        verify(nodeRelations, never()).create(any(), any());
    }

    @Test
    void reviewBatchRejectsEmptyOrDuplicateIdsWithoutReviewing() {
        AuthenticatedContext admin = actor();
        when(administratorGuard.requireHumanAdministrator(admin)).thenReturn(reviewerId);

        assertThatThrownBy(
                        () ->
                                service()
                                        .reviewBatch(
                                                java.util.List.of(),
                                                AppAuthorizationService.Decision.APPROVED,
                                                null,
                                                admin))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode().value())
                .isEqualTo(400);

        UUID duplicate = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                service()
                                        .reviewBatch(
                                                java.util.List.of(duplicate, duplicate),
                                                AppAuthorizationService.Decision.APPROVED,
                                                null,
                                                admin))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode().value())
                .isEqualTo(400);

        verify(relations, never()).findRequestForUpdate(any());
    }

    @Test
    void submitPackCreatesOneRequestPerRequestableActionWhenComplete() {
        UUID serviceIdentityId = UUID.randomUUID();
        UUID instanceId = UUID.randomUUID();
        AuthenticatedContext appContext =
                new AuthenticatedContext(
                        "client-1",
                        serviceIdentityId,
                        null,
                        Map.of(
                                "appNodeId",
                                appId.toString(),
                                "instanceNodeId",
                                instanceId.toString()));
        when(actorResolver.resolve(appContext))
                .thenReturn(
                        new io.framework.core.node.RelationActorResolver.RelationActor(
                                "SERVICE", serviceIdentityId, appId, "client-1", instanceId));

        var declaration =
                new NodeManifest.Entry(
                        "organization.unit.list",
                        NodeManifest.Exposure.EXTERNAL,
                        NodeManifest.Requirement.REQUIRED,
                        NodeManifest.Requirement.NOT_REQUIRED,
                        NodeManifest.Requirement.REQUIRED,
                        mapper.createObjectNode(),
                        mapper.createObjectNode());
        GateRegistry.RegisteredEntry registered =
                new GateRegistry.RegisteredEntry(
                        targetId,
                        "APP.io.framework.organization/DIRECTORY",
                        declaration,
                        (NodeHandler) null);
        when(gate.externalEntries()).thenReturn(java.util.List.of(registered));
        when(nodes.isActive(targetId)).thenReturn(true);
        when(gate.find("organization.unit.list")).thenReturn(registered);
        when(manifestAuthorization.requireCurrentDeclaration(appId, "1", "organization.unit.list"))
                .thenReturn(
                        new io.framework.api.app.AppManifestSnapshot(
                                appId,
                                "1",
                                java.util.Set.of("organization.unit.list"),
                                "a".repeat(64)));
        var created =
                new NodeRelationDtos.RelationView(
                        requestId,
                        appId,
                        "APP.REQUESTS_ACTION",
                        targetId,
                        appId,
                        "ACTIVE",
                        true,
                        mapper.createObjectNode(),
                        mapper.createObjectNode(),
                        null,
                        null,
                        1,
                        null,
                        null);
        when(nodeRelations.create(any(NodeRelationDtos.CreateRequest.class), eq(appContext)))
                .thenReturn(created);

        var result = service().submitPack("pack.baseline", "1", appContext);

        assertThat(result.packId()).isEqualTo("pack.baseline");
        assertThat(result.actionIds()).containsExactly("organization.unit.list");
        assertThat(result.requests()).containsExactly(created);
        verify(nodeRelations, times(1)).create(any(), eq(appContext));
    }
}
