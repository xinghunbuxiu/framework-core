package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.framework.api.security.AuthenticatedContext;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RelationActorResolverTest {
    private final RelationActorResolver resolver = new RelationActorResolver();

    @Test
    void humanPrincipalDeclaresAsItsOwnHumanNode() {
        UUID human = UUID.randomUUID();
        var actor = resolver.resolve(new AuthenticatedContext(null, null, human, Map.of()));

        assertThat(actor.kind()).isEqualTo("HUMAN");
        assertThat(actor.actorNodeId()).isEqualTo(human);
        assertThat(actor.declarerNodeId()).isEqualTo(human);
        assertThat(actor.clientId()).isNull();
        assertThat(actor.instanceNodeId()).isNull();
    }

    @Test
    void servicePrincipalActsAsServiceIdentityButDeclaresAsBoundApp() {
        UUID serviceIdentity = UUID.randomUUID();
        UUID app = UUID.randomUUID();
        UUID instance = UUID.randomUUID();
        var context =
                new AuthenticatedContext(
                        "client-1",
                        serviceIdentity,
                        null,
                        Map.of("appNodeId", app.toString(), "instanceNodeId", instance.toString()));

        var actor = resolver.resolve(context);

        assertThat(actor.kind()).isEqualTo("SERVICE");
        assertThat(actor.actorNodeId()).isEqualTo(serviceIdentity);
        assertThat(actor.declarerNodeId()).isEqualTo(app);
        assertThat(actor.clientId()).isEqualTo("client-1");
        assertThat(actor.instanceNodeId()).isEqualTo(instance);
    }

    @Test
    void rejectsMissingOrAmbiguousPrincipal() {
        assertThatThrownBy(() -> resolver.resolve(null))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                resolver.resolve(
                                        new AuthenticatedContext(null, null, null, Map.of())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                resolver.resolve(
                                        new AuthenticatedContext(
                                                "client",
                                                UUID.randomUUID(),
                                                UUID.randomUUID(),
                                                Map.of())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void rejectsIncompleteServiceProvenance() {
        assertThatThrownBy(
                        () ->
                                resolver.resolve(
                                        new AuthenticatedContext(
                                                "client",
                                                UUID.randomUUID(),
                                                null,
                                                Map.of("appNodeId", UUID.randomUUID().toString()))))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                resolver.resolve(
                                        new AuthenticatedContext(
                                                "client",
                                                UUID.randomUUID(),
                                                null,
                                                Map.of(
                                                        "appNodeId",
                                                        "not-a-uuid",
                                                        "instanceNodeId",
                                                        UUID.randomUUID().toString()))))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
}
