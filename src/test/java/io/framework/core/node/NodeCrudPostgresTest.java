package io.framework.core.node;

import io.framework.core.FrameworkCoreApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@SpringBootTest(classes = FrameworkCoreApplication.class)
class NodeCrudPostgresTest {
    private static final UUID PLATFORM_TYPE = UUID.fromString("00000000-0000-4000-8000-000000000001");
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("framework").withUsername("framework").withPassword("framework");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired NodeService service;
    @Autowired JdbcTemplate jdbc;
    UUID rootId;
    UUID typeId;

    @BeforeEach
    void seed() {
        jdbc.update("DELETE FROM fw_node");
        jdbc.update("DELETE FROM fw_node_type");
        rootId = UUID.randomUUID();
        typeId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO fw_node_type(id,namespace,code,name,registered_by_node_id)
            VALUES (?, 'SYS', 'PLATFORM', 'Platform', ?)
            """, PLATFORM_TYPE, rootId);
        jdbc.update("""
            INSERT INTO fw_node(id,type_id,name,status,owner_node_id,parent_node_id)
            VALUES (?,?,?,'ACTIVE',?,NULL)
            """, rootId, PLATFORM_TYPE, "Platform Root", rootId);
        jdbc.update("""
            INSERT INTO fw_node_type(id,namespace,code,name,registered_by_node_id)
            VALUES (?, 'APP.demo', 'RESOURCE', 'Resource', ?)
            """, typeId, rootId);
    }

    @Test
    void createReadUpdateListAndTombstone() {
        var created = service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Alpha", "first"));
        assertThat(created.status()).isEqualTo("PENDING");
        assertThat(service.get(created.id()).name()).isEqualTo("Alpha");
        var updated = service.update(created.id(), new NodeDtos.UpdateRequest("Beta", "changed", created.revision()));
        assertThat(updated.name()).isEqualTo("Beta");
        assertThat(updated.revision()).isEqualTo(created.revision() + 1);
        assertThat(service.list(rootId, typeId, null, 0, 20).total()).isEqualTo(1);
        service.delete(updated.id(), updated.revision());
        assertThat(service.list(rootId, typeId, null, 0, 20).total()).isZero();
    }

    @Test
    void rejectsStaleRevision() {
        var created = service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Alpha", null));
        service.update(created.id(), new NodeDtos.UpdateRequest("Beta", null, created.revision()));
        assertThatThrownBy(() -> service.update(created.id(),
            new NodeDtos.UpdateRequest("Gamma", null, created.revision())))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void refusesDeletingNodeWithChildren() {
        var parent = service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Parent", null));
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", parent.id());
        service.create(new NodeDtos.CreateRequest(typeId, rootId, parent.id(), "Child", null));
        assertThatThrownBy(() -> service.delete(parent.id(), parent.revision()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
    @Test
    void rejectsUnknownTypeOwnerAndParent() {
        assertThatThrownBy(() -> service.create(new NodeDtos.CreateRequest(
            UUID.randomUUID(), rootId, rootId, "Bad type", null)))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(() -> service.create(new NodeDtos.CreateRequest(
            typeId, UUID.randomUUID(), rootId, "Bad owner", null)))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(() -> service.create(new NodeDtos.CreateRequest(
            typeId, rootId, UUID.randomUUID(), "Bad parent", null)))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void tombstonedNodeIsNotReadable() {
        var created = service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Disposable", null));
        service.delete(created.id(), created.revision());
        assertThatThrownBy(() -> service.get(created.id()))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void listSupportsStablePaginationAndAllowsDuplicateNames() {
        service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Same name", null));
        service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Same name", null));
        var firstPage = service.list(rootId, typeId, "PENDING", 0, 1);
        var secondPage = service.list(rootId, typeId, "PENDING", 1, 1);
        assertThat(firstPage.total()).isEqualTo(2);
        assertThat(firstPage.items()).hasSize(1);
        assertThat(secondPage.items()).hasSize(1);
        assertThat(firstPage.items().get(0).id()).isNotEqualTo(secondPage.items().get(0).id());
    }

}