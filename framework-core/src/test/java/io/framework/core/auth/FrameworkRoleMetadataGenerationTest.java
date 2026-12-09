package io.framework.core.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FrameworkRoleMetadataGenerationTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void compileTimeProcessorGeneratesDeterministicPlatformRoleMetadata() throws Exception {
        try (var input = getClass().getClassLoader()
                .getResourceAsStream("META-INF/framework/role-definitions.json")) {
            assertNotNull(input, "role metadata must be generated during compilation");
            JsonNode document = mapper.readTree(input);
            assertEquals(1, document.path("schemaVersion").asInt());
            JsonNode roles = document.path("roles");
            assertTrue(roles.isArray());
            assertEquals(2, roles.size());
            assertEquals("DEVELOPER", roles.get(0).path("code").asText());
            assertEquals("PLATFORM_ADMINISTRATOR", roles.get(1).path("code").asText());
            assertTrue(roles.get(0).path("permissions").isArray());
            assertEquals(0, roles.get(0).path("permissions").size());
            assertTrue(roles.get(1).path("permissions").isArray());
            assertEquals(0, roles.get(1).path("permissions").size());
        }
    }
}
