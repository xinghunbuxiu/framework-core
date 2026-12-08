package io.framework.core.gate;

import io.framework.api.node.NodeManifest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.framework.core.FrameworkCoreApplication;
import io.framework.core.auth.HumanIdentityService;
import io.framework.core.node.PlatformBootstrap;
import io.framework.core.node.NodeDtos;
import io.framework.core.node.NodeService;
import io.framework.core.node.NodeTypeDtos;
import io.framework.core.node.NodeTypeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers
@SpringBootTest(classes = FrameworkCoreApplication.class)
@AutoConfigureMockMvc
class HumanGateIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
        .withDatabaseName("framework_human_gate").withUsername("framework").withPassword("framework");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("framework.auth.service-token-signing-secret",
            () -> "test-only-signing-secret-at-least-32-bytes-long");
    }

    @Autowired PlatformBootstrap bootstrap;
    @Autowired NodeService nodes;
    @Autowired NodeTypeService nodeTypes;
    @Autowired HumanIdentityService humans;
    @Autowired GateRegistry gateRegistry;
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;

    private UUID businessNodeId;
    private long businessNodeRevision;
    private static final String ACTION = "test.human.profile";

    @BeforeEach
    void setUp() {
        bootstrap.initialize();
        jdbc.update("DELETE FROM fw_auth_human_refresh_token");
        jdbc.update("DELETE FROM fw_auth_human_session");
        jdbc.update("DELETE FROM fw_auth_human_credential");
        var type = nodeTypes.create(new NodeTypeDtos.CreateRequest("APP.test", "BUSINESS_PROFILE",
            "Business Profile", PlatformBootstrap.PLATFORM_NODE_ID, null, null, null, null, null));
        var businessNode = nodes.create(new NodeDtos.CreateRequest(type.id(),
            PlatformBootstrap.PLATFORM_NODE_ID, PlatformBootstrap.PLATFORM_NODE_ID, "Business Profile", null));
        businessNodeId = businessNode.id();
        gateRegistry.unregister(businessNodeId);
        businessNodeRevision = businessNode.revision();
        jdbc.update("UPDATE fw_node SET status='ACTIVE' WHERE id=?", businessNodeId);
    }

    @Test
    void humanLoginTokenIsAuthenticatedByAuthAndDispatchedByGateToBusinessNode() throws Exception {
        var identity = humans.create("Gate Human", "gate-human@example.com", "a-strong-password-123");
        JsonNode login = mapper.readTree(mockMvc.perform(post("/auth/human/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"identifier":"gate-human@example.com","password":"a-strong-password-123"}
                    """))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString());

        String accessToken = login.path("accessToken").asText();
        assertThat(accessToken).isNotBlank();
        assertThat(login.path("refreshToken").asText()).isNotBlank();

        JsonNode schema = mapper.readTree("""
            {"type":"object","additionalProperties":false,
             "properties":{"requestedBy":{"type":"string"}},
             "required":["requestedBy"]}
            """);
        JsonNode outputSchema = mapper.readTree("""
            {"type":"object","additionalProperties":false,
             "properties":{"businessNode":{"type":"string"},"humanIdentity":{"type":"string"}},
             "required":["businessNode","humanIdentity"]}
            """);
        NodeManifest.Entry entry = new NodeManifest.Entry(ACTION, NodeManifest.Exposure.EXTERNAL,
            NodeManifest.Requirement.NOT_REQUIRED, NodeManifest.Requirement.REQUIRED,
            NodeManifest.Requirement.NOT_REQUIRED, schema, outputSchema);
        gateRegistry.register(new NodeManifest("1", businessNodeId, "APP.BUSINESS_PROFILE", List.of(entry)),
            Map.of(ACTION, (input, context) -> mapper.createObjectNode()
                .put("businessNode", businessNodeId.toString())
                .put("humanIdentity", context.humanNodeId().toString())));

        try {
            mockMvc.perform(post("/gate/invoke")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"requestedBy":"human"}}
                        """))
                .andExpect(status().isUnauthorized());

            String response = mockMvc.perform(post("/gate/invoke")
                    .header("Authorization", "Bearer " + accessToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""
                        {"action":"test.human.profile","input":{"requestedBy":"human"}}
                        """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

            JsonNode output = mapper.readTree(response);
            assertThat(output.path("businessNode").asText()).isEqualTo(businessNodeId.toString());
            assertThat(output.path("humanIdentity").asText()).isEqualTo(identity.humanIdentityNodeId().toString());

            var archived = nodes.archive(businessNodeId, businessNodeRevision);
            assertThat(archived.status()).isEqualTo("ARCHIVED");
            assertThat(archived.archivedAt()).isNotNull();
            assertThat(gateRegistry.find(ACTION)).isNull();
        } finally {
            gateRegistry.unregister(businessNodeId);
        }
    }
}
