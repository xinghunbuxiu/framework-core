package io.framework.core.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.api.app.CallerApp;
import io.framework.api.node.NodeStatus;
import io.framework.core.node.PlatformBootstrap;
import java.sql.SQLException;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockDataProvider;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class CallerAppResolverTest {
    private final UUID appNodeId = UUID.fromString("00000000-0000-4000-8000-000000000111");

    @Test
    void findEmptyWhenNull() {
        assertThat(resolver(emptyProvider()).find(null)).isEmpty();
    }

    @Test
    void findEmptyWhenNodeMissing() {
        assertThat(resolver(emptyProvider()).find(appNodeId)).isEmpty();
    }

    @Test
    void findEmptyWhenNotAppType() {
        assertThat(
                        resolver(
                                        rowProvider(
                                                PlatformBootstrap.PLATFORM_TYPE_ID,
                                                NodeStatus.ACTIVE.code(),
                                                "{\"appCode\":\"demo.app\"}"))
                                .find(appNodeId))
                .isEmpty();
    }

    @Test
    void findEmptyWhenNotActive() {
        assertThat(
                        resolver(
                                        rowProvider(
                                                PlatformBootstrap.APP_TYPE_ID,
                                                NodeStatus.PENDING.code(),
                                                "{\"appCode\":\"demo.app\"}"))
                                .find(appNodeId))
                .isEmpty();
    }

    @Test
    void findEmptyWhenAppCodeInvalid() {
        assertThat(
                        resolver(
                                        rowProvider(
                                                PlatformBootstrap.APP_TYPE_ID,
                                                NodeStatus.ACTIVE.code(),
                                                "{\"appCode\":\"Bad.Code\"}"))
                                .find(appNodeId))
                .isEmpty();
    }

    @Test
    void findReturnsCallerApp() {
        CallerApp caller =
                resolver(
                                rowProvider(
                                        PlatformBootstrap.APP_TYPE_ID,
                                        NodeStatus.ACTIVE.code(),
                                        "{\"appCode\":\"demo.app\"}"))
                        .find(appNodeId)
                        .orElseThrow();
        assertThat(caller.appNodeId()).isEqualTo(appNodeId);
        assertThat(caller.ownerAppCode()).isEqualTo("demo.app");
    }

    @Test
    void requireFailsClosed() {
        assertThatThrownBy(() -> resolver(emptyProvider()).require(appNodeId))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    private static CallerAppResolver resolver(MockDataProvider provider) {
        DSLContext dsl = DSL.using(new MockConnection(provider), SQLDialect.POSTGRES);
        return new CallerAppResolver(dsl, new ObjectMapper());
    }

    private static MockDataProvider emptyProvider() {
        return ctx ->
                new MockResult[] {new MockResult(0, DSL.using(SQLDialect.POSTGRES).newResult())};
    }

    private MockDataProvider rowProvider(UUID typeId, String status, String attributesJson) {
        return ctx -> {
            try {
                var dsl = DSL.using(SQLDialect.POSTGRES);
                var result =
                        dsl.newResult(
                                DSL.field("id", UUID.class),
                                DSL.field("type_id", UUID.class),
                                DSL.field("status", String.class),
                                DSL.field("attributes", org.jooq.JSONB.class));
                result.add(
                        dsl.newRecord(
                                        DSL.field("id", UUID.class),
                                        DSL.field("type_id", UUID.class),
                                        DSL.field("status", String.class),
                                        DSL.field("attributes", org.jooq.JSONB.class))
                                .values(
                                        appNodeId,
                                        typeId,
                                        status,
                                        org.jooq.JSONB.valueOf(attributesJson)));
                return new MockResult[] {new MockResult(1, result)};
            } catch (Exception exception) {
                throw new SQLException(exception);
            }
        };
    }
}
