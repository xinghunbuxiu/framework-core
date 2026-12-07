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
    @Autowired NodeAttrService nodeAttrService;
    @Autowired NodeTypeService nodeTypeService;
    @Autowired PlatformBootstrap platformBootstrap;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    UUID rootId;
    UUID typeId;

    @BeforeEach
    void seed() {
        rootId = PlatformBootstrap.PLATFORM_NODE_ID;
        jdbc.update("DELETE FROM fw_node_attr WHERE node_id <> ?", rootId);
        jdbc.update("DELETE FROM fw_node WHERE id <> ?", rootId);
        jdbc.update("DELETE FROM fw_node_type WHERE id <> ?", PLATFORM_TYPE);
        platformBootstrap.initialize();
        typeId = UUID.randomUUID();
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

    @Test
    void nodeTypeCanBeRegisteredReadAndUsedToCreateNode() {
        var type = nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "SERVICE", "Service", rootId, null, null, null, null, "service node type"));
        assertThat(type.status()).isEqualTo("ACTIVE");
        assertThat(type.attributesSchema().get("type").asText()).isEqualTo("object");
        assertThat(nodeTypeService.get(type.id()).code()).isEqualTo("SERVICE");

        var node = service.create(new NodeDtos.CreateRequest(type.id(), rootId, rootId, "Service instance", null));
        assertThat(node.typeId()).isEqualTo(type.id());
    }

    @Test
    void nodeTypeUpdateIncrementsRevisionAndSchemaVersionOnlyWhenSchemaChanges() throws Exception {
        var type = nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "SCHEMA_TEST", "Schema test", rootId, null, null, null, null, null));
        var schema = objectMapper.readTree("{\"type\":\"object\",\"required\":[\"key\"]}");
        var update = new NodeTypeDtos.UpdateRequest("Schema test v2", schema,
            objectMapper.readTree("{\"outgoing\":[]}"), objectMapper.readTree("{}"),
            objectMapper.readTree("{}"), "updated", type.revision());
        var changed = nodeTypeService.update(type.id(), update);
        assertThat(changed.revision()).isEqualTo(type.revision() + 1);
        assertThat(changed.schemaVersion()).isEqualTo(type.schemaVersion() + 1);

        var sameSchema = new NodeTypeDtos.UpdateRequest("Schema test v3", schema,
            objectMapper.readTree("{\"outgoing\":[]}"), objectMapper.readTree("{}"),
            objectMapper.readTree("{}"), "updated again", changed.revision());
        var unchanged = nodeTypeService.update(type.id(), sameSchema);
        assertThat(unchanged.schemaVersion()).isEqualTo(changed.schemaVersion());
    }

    @Test
    void nodeTypeRejectsInactiveRegistrarAndNonObjectSchema() throws Exception {
        var pending = service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Pending registrar", null));
        assertThatThrownBy(() -> nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "BAD_REGISTRAR", "Bad registrar", pending.id(), null, null, null, null, null)))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var invalidSchema = objectMapper.readTree("[]");
        assertThatThrownBy(() -> nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "BAD_SCHEMA", "Bad schema", rootId, invalidSchema, null, null, null, null)))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void nodeTypeRetirementIsLogicalAndRevisionProtected() {
        var type = nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "RETIRABLE", "Retirable", rootId, null, null, null, null, null));
        nodeTypeService.retire(type.id(), type.revision());
        assertThat(nodeTypeService.get(type.id()).status()).isEqualTo("RETIRED");
        assertThat(nodeTypeService.list("APP.demo", "RETIRED", 0, 20).total()).isEqualTo(1);
        assertThatThrownBy(() -> nodeTypeService.update(type.id(), new NodeTypeDtos.UpdateRequest(
            "No update", objectMapper.createObjectNode(), objectMapper.createObjectNode(),
            objectMapper.createObjectNode(), objectMapper.createObjectNode(), null, type.revision())))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void nodeTypeRejectsStaleRevisionAndDuplicateCode() {
        var type = nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "UNIQUE_TYPE", "Unique", rootId, null, null, null, null, null));
        assertThatThrownBy(() -> nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "UNIQUE_TYPE", "Duplicate", rootId, null, null, null, null, null)))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        var update = new NodeTypeDtos.UpdateRequest("Updated", objectMapper.createObjectNode(),
            objectMapper.createObjectNode(), objectMapper.createObjectNode(), objectMapper.createObjectNode(),
            null, type.revision());
        nodeTypeService.update(type.id(), update);
        assertThatThrownBy(() -> nodeTypeService.update(type.id(), update))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test
    void platformBootstrapIsIdempotentAndCreatesReservedRoot() {
        platformBootstrap.initialize();
        platformBootstrap.initialize();
        assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM fw_node_type WHERE id=? AND namespace='SYS' AND code='PLATFORM'",
            Integer.class, PlatformBootstrap.PLATFORM_TYPE_ID)).isEqualTo(1);
        assertThat(jdbc.queryForObject(
            "SELECT count(*) FROM fw_node WHERE id=? AND type_id=? AND owner_node_id=? AND parent_node_id IS NULL",
            Integer.class, PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_TYPE_ID,
            PlatformBootstrap.PLATFORM_NODE_ID)).isEqualTo(1);
    }

    @Test
    void nodeAttributesAreCreatedAndSupportReplacePatchAndClear() throws Exception {
        var node = service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "With attrs", null));
        var initial = nodeAttrService.get(node.id());
        assertThat(initial.attributes().isEmpty()).isTrue();
        assertThat(initial.version()).isEqualTo(1);

        var replaced = nodeAttrService.replace(node.id(), new NodeAttrDtos.ReplaceRequest(
            objectMapper.readTree("{\"title\":\"first\",\"nested\":{\"x\":1}}"), initial.version()));
        assertThat(replaced.version()).isEqualTo(2);
        var patched = nodeAttrService.patch(node.id(), new NodeAttrDtos.PatchRequest(
            objectMapper.readTree("{\"title\":\"next\",\"nested\":{\"x\":null,\"y\":2}}"),
            replaced.version()));
        assertThat(patched.attributes().get("title").asText()).isEqualTo("next");
        assertThat(patched.attributes().get("nested").has("x")).isFalse();
        assertThat(patched.attributes().get("nested").get("y").asInt()).isEqualTo(2);

        var cleared = nodeAttrService.clear(node.id(), patched.version());
        assertThat(cleared.attributes().isEmpty()).isTrue();
        assertThat(cleared.version()).isEqualTo(4);
    }

    @Test
    void nodeAttributesEnforceNodeTypeSchemaAndOptimisticVersion() throws Exception {
        var schema = objectMapper.readTree("""
            {"type":"object","properties":{"label":{"type":"string"}},"additionalProperties":false}
            """);
        var type = nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "STRICT_ATTRS", "Strict attributes", rootId, schema, null, null, null, null));
        var node = service.create(new NodeDtos.CreateRequest(type.id(), rootId, rootId, "Strict node", null));
        var initial = nodeAttrService.get(node.id());
        assertThatThrownBy(() -> nodeAttrService.replace(node.id(), new NodeAttrDtos.ReplaceRequest(
            objectMapper.readTree("{\"unknown\":true}"), initial.version())))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var saved = nodeAttrService.replace(node.id(), new NodeAttrDtos.ReplaceRequest(
            objectMapper.readTree("{\"label\":\"valid\"}"), initial.version()));
        assertThatThrownBy(() -> nodeAttrService.replace(node.id(), new NodeAttrDtos.ReplaceRequest(
            objectMapper.readTree("{\"label\":\"stale\"}"), initial.version())))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(saved.version()).isEqualTo(2);
    }

    @Test
    void nodeTypeSchemaCannotInvalidateExistingNodeAttributes() throws Exception {
        var schema = objectMapper.readTree("""
            {"type":"object","properties":{"label":{"type":"string"}},"additionalProperties":false}
            """);
        var type = nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "SCHEMA_GUARD", "Schema guard", rootId, schema, null, null, null, null));
        var node = service.create(new NodeDtos.CreateRequest(type.id(), rootId, rootId, "Guarded node", null));
        var attr = nodeAttrService.get(node.id());
        nodeAttrService.replace(node.id(), new NodeAttrDtos.ReplaceRequest(
            objectMapper.readTree("{\"label\":\"text\"}"), attr.version()));

        var incompatible = objectMapper.readTree("""
            {"type":"object","properties":{"label":{"type":"integer"}},"additionalProperties":false}
            """);
        var request = new NodeTypeDtos.UpdateRequest("Schema guard v2", incompatible,
            objectMapper.readTree("{\"outgoing\":[]}"), objectMapper.createObjectNode(),
            objectMapper.createObjectNode(), null, type.revision());
        assertThatThrownBy(() -> nodeTypeService.update(type.id(), request))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(nodeTypeService.get(type.id()).schemaVersion()).isEqualTo(type.schemaVersion());
        assertThat(nodeAttrService.get(node.id()).attributes().get("label").asText()).isEqualTo("text");
    }

    @Test
    void nodeAttributesSupportBatchRead() {
        var first = service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Batch one", null));
        var second = service.create(new NodeDtos.CreateRequest(typeId, rootId, rootId, "Batch two", null));
        var batch = nodeAttrService.batchGet(java.util.List.of(first.id(), second.id(), first.id()));
        assertThat(batch.items()).hasSize(2);
        assertThat(batch.items()).extracting(NodeAttrDtos.NodeAttrView::nodeId)
            .containsExactlyInAnyOrder(first.id(), second.id());
    }

    @Test
    void nodeCreationValidatesAndPersistsInitialAttributes() throws Exception {
        var schema = objectMapper.readTree("""
            {"type":"object","properties":{"label":{"type":"string"}},"required":["label"],"additionalProperties":false}
            """);
        var type = nodeTypeService.create(new NodeTypeDtos.CreateRequest(
            "APP.demo", "REQUIRED_ATTR", "Required attribute", rootId, schema, null, null, null, null));
        assertThatThrownBy(() -> service.create(new NodeDtos.CreateRequest(
            type.id(), rootId, rootId, "Missing required attribute", null)))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);

        var node = service.create(new NodeDtos.CreateRequest(type.id(), rootId, rootId,
            "Has required attribute", null, objectMapper.readTree("{\"label\":\"present\"}")));
        assertThat(nodeAttrService.get(node.id()).attributes().get("label").asText()).isEqualTo("present");
    }

}
