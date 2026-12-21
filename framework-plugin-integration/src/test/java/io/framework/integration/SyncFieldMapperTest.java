package io.framework.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.integration.SyncFieldMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyncFieldMapperTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void copiesAndConsts() throws Exception {
        ArrayNode rules = mapper.createArrayNode();
        rules.add(mapper.createObjectNode().put("op", "copy").put("from", "order.id").put("to", "externalId"));
        rules.add(mapper.createObjectNode().put("op", "const").put("to", "source").put("value", "fw"));
        ObjectNode out = SyncFieldMapper.apply("{\"order\":{\"id\":\"9\"}}", rules);
        assertEquals("9", out.path("externalId").asText());
        assertEquals("fw", out.path("source").asText());
    }

    @Test
    void failsClosedOnMissingCopyPath() throws Exception {
        ArrayNode rules = mapper.createArrayNode();
        rules.add(mapper.createObjectNode().put("op", "copy").put("from", "missing").put("to", "x"));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> SyncFieldMapper.apply("{}", rules));
        assertTrue(error.getMessage().contains("missing"));
    }

    @Test
    void validateSpecRequiresArrays() {
        ObjectNode spec = mapper.createObjectNode();
        spec.putArray("request");
        spec.putArray("response");
        SyncFieldMapper.validateSpec(spec);
        assertThrows(IllegalArgumentException.class, () -> SyncFieldMapper.validateSpec(mapper.createObjectNode()));
    }
}
