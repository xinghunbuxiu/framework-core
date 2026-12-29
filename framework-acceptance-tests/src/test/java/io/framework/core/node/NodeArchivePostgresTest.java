package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.FrameworkCoreApplication;
import io.framework.testing.PostgresTestDatabase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = FrameworkCoreApplication.class)
class NodeArchivePostgresTest {
    private static final UUID ROOT_ID = PlatformBootstrap.PLATFORM_NODE_ID;
    private static final UUID PLATFORM_TYPE_ID =
            UUID.fromString("00000000-0000-4000-8000-000000000001");

    @RegisterExtension
    static final PostgresTestDatabase POSTGRES = new PostgresTestDatabase("framework_node_archive");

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
    @Autowired NodeTypeService nodeTypes;
    @Autowired NodeAttrService attributes;
    @Autowired PlatformBootstrap bootstrap;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;

    private UUID typeId;

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        jdbc.update("DELETE FROM fw_node_relation_audit_event");
        jdbc.update("DELETE FROM fw_node_relation");
        jdbc.update("DELETE FROM fw_platform_role_catalog_entry");
        jdbc.update("DELETE FROM fw_node_attr WHERE node_id <> ?", ROOT_ID);
        jdbc.update("DELETE FROM fw_node WHERE id <> ?", ROOT_ID);
        jdbc.update("DELETE FROM fw_node_type WHERE id <> ?", PLATFORM_TYPE_ID);
        typeId =
                nodeTypes
                        .create(
                                new NodeTypeDtos.CreateRequest(
                                        "APP.archive",
                                        "RESOURCE",
                                        "Resource",
                                        ROOT_ID,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null))
                        .id();
    }

    @Test
    void archivePreservesNodeAndMakesItReadOnly() {
        var node = createNode("Archive target", ROOT_ID);

        var archived = nodes.archive(node.id(), node.revision());

        assertThat(archived.status()).isEqualTo("ARCHIVED");
        assertThat(archived.archivedAt()).isNotNull();
        assertThat(archived.archivedFromStatus()).isEqualTo("PENDING");
        assertThat(nodes.get(node.id()).status()).isEqualTo("ARCHIVED");
        assertThat(nodes.list(null, typeId, "ARCHIVED", 0, 20).total()).isEqualTo(1);

        var patch = mapper.createObjectNode().put("note", "changed");
        assertThatThrownBy(
                        () ->
                                attributes.replace(
                                        node.id(), new NodeAttrDtos.ReplaceRequest(patch, 1L)))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Archived Node attributes are read-only");
        assertThatThrownBy(
                        () ->
                                nodes.update(
                                        node.id(),
                                        new NodeDtos.UpdateRequest(
                                                "Changed", null, archived.revision())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThatThrownBy(() -> nodes.delete(node.id(), archived.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Archived Nodes cannot be tombstoned");
        assertThatThrownBy(() -> nodes.archive(node.id(), archived.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("already archived");
    }

    @Test
    void archiveRequiresCurrentRevisionAndNoActiveDependents() {
        var parent = createNode("Parent", ROOT_ID);
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", parent.id());
        createNode("Child", parent.id());

        assertThatThrownBy(() -> nodes.archive(parent.id(), parent.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("active dependents");

        jdbc.update(
                "DELETE FROM fw_node_attr WHERE node_id IN (SELECT id FROM fw_node WHERE parent_node_id=?)",
                parent.id());
        jdbc.update("DELETE FROM fw_node WHERE parent_node_id=?", parent.id());
        var changed =
                nodes.update(
                        parent.id(),
                        new NodeDtos.UpdateRequest("Parent updated", null, parent.revision()));
        assertThatThrownBy(() -> nodes.archive(parent.id(), parent.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("revision conflict");
        assertThat(nodes.get(parent.id()).revision()).isEqualTo(changed.revision());
    }

    @Test
    void platformRootCannotBeArchived() {
        var root = nodes.get(ROOT_ID);
        assertThatThrownBy(() -> nodes.archive(ROOT_ID, root.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Platform root Node cannot be archived");
        assertThatThrownBy(
                        () ->
                                nodes.update(
                                        ROOT_ID,
                                        new NodeDtos.UpdateRequest(
                                                "Changed root", null, root.revision())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Platform root Node cannot be updated");
        assertThatThrownBy(() -> nodes.delete(ROOT_ID, root.revision()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .hasMessageContaining("Platform root Node cannot be deleted");
    }

    private NodeDtos.NodeView createNode(String name, UUID parentId) {
        return nodes.create(new NodeDtos.CreateRequest(typeId, ROOT_ID, parentId, name, null));
    }
}
