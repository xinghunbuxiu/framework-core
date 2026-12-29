package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.node.NodeStatus;
import io.framework.core.FrameworkCoreApplication;
import io.framework.testing.PostgresTestDatabase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.server.ResponseStatusException;

/** 存量 APP 补 appCode 后才能激活（ADR-0161）。 */
@SpringBootTest(classes = FrameworkCoreApplication.class)
class AppCodeActivationPostgresTest {
    @RegisterExtension
    static final PostgresTestDatabase POSTGRES =
            new PostgresTestDatabase("framework_app_code_activation");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add(
                "framework.auth.service-token-signing-secret",
                () -> "test-only-signing-secret-at-least-32-bytes-long");
        registry.add(
                "framework.auth.gate-audience-uri", () -> "https://framework.example.test/gate");
    }

    @Autowired NodeService nodes;
    @Autowired NodeAttrService attrs;
    @Autowired ObjectMapper mapper;

    @Test
    void activatePendingAppRequiresAppCode() {
        var pending =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.APP_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "No Code App",
                                null,
                                null));
        assertThatThrownBy(() -> nodes.activatePending(pending.id(), pending.revision()))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        var current = attrs.get(pending.id());
        ObjectNode patch = mapper.createObjectNode().put("appCode", "repair.demo.app");
        attrs.replace(pending.id(), new NodeAttrDtos.ReplaceRequest(patch, current.version()));
        var active = nodes.activatePending(pending.id(), pending.revision());
        assertThat(active.status()).isEqualTo(NodeStatus.ACTIVE.code());
    }

    @Test
    void attrReplaceRejectsDuplicateAppCode() {
        JsonNode first = mapper.createObjectNode().put("appCode", "shared.code.app");
        var a =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.APP_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "App A",
                                null,
                                first));
        nodes.activatePending(a.id(), a.revision());

        var b =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.APP_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "App B",
                                null,
                                null));
        var current = attrs.get(b.id());
        JsonNode clash = mapper.createObjectNode().put("appCode", "shared.code.app");
        assertThatThrownBy(
                        () ->
                                attrs.replace(
                                        b.id(),
                                        new NodeAttrDtos.ReplaceRequest(clash, current.version())))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void activatedAppCodeCannotBeChangedOrClearedByGenericAttributeWrites() {
        JsonNode original = mapper.createObjectNode().put("appCode", "stable.tenant.app");
        var pending =
                nodes.create(
                        new NodeDtos.CreateRequest(
                                PlatformBootstrap.APP_TYPE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                PlatformBootstrap.PLATFORM_NODE_ID,
                                "Stable App",
                                null,
                                original));
        nodes.activatePending(pending.id(), pending.revision());
        var current = attrs.get(pending.id());

        JsonNode replacement = mapper.createObjectNode().put("appCode", "other.tenant.app");
        assertImmutable(
                () ->
                        attrs.replace(
                                pending.id(),
                                new NodeAttrDtos.ReplaceRequest(replacement, current.version())));
        assertImmutable(
                () ->
                        attrs.patch(
                                pending.id(),
                                new NodeAttrDtos.PatchRequest(
                                        mapper.createObjectNode().putNull("appCode"),
                                        current.version())));
        assertImmutable(() -> attrs.clear(pending.id(), current.version()));

        assertThat(attrs.get(pending.id()).attributes().path("appCode").asText())
                .isEqualTo("stable.tenant.app");
    }

    private static void assertImmutable(
            org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation)
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(
                        exception -> {
                            ResponseStatusException status = (ResponseStatusException) exception;
                            assertThat(status.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                            assertThat(status.getReason())
                                    .isEqualTo("Activated APP attributes.appCode is immutable");
                        });
    }
}
