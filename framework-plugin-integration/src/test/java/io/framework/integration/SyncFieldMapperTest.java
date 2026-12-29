package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.framework.api.integration.SyncFieldMapper;
import org.junit.jupiter.api.Test;

class SyncFieldMapperTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void copiesAndConsts() throws Exception {
        ArrayNode rules = mapper.createArrayNode();
        rules.add(
                mapper.createObjectNode()
                        .put("op", "copy")
                        .put("from", "order.id")
                        .put("to", "externalId"));
        rules.add(
                mapper.createObjectNode()
                        .put("op", "const")
                        .put("to", "source")
                        .put("value", "fw"));
        ObjectNode out = SyncFieldMapper.apply("{\"order\":{\"id\":\"9\"}}", rules);
        assertEquals("9", out.path("externalId").asText());
        assertEquals("fw", out.path("source").asText());
    }

    @Test
    void failsClosedOnMissingCopyPath() throws Exception {
        ArrayNode rules = mapper.createArrayNode();
        rules.add(
                mapper.createObjectNode().put("op", "copy").put("from", "missing").put("to", "x"));
        IllegalArgumentException error =
                assertThrows(
                        IllegalArgumentException.class, () -> SyncFieldMapper.apply("{}", rules));
        assertTrue(error.getMessage().contains("missing"));
    }

    @Test
    void validateSpecRequiresArrays() {
        ObjectNode spec = mapper.createObjectNode();
        spec.putArray("request");
        spec.putArray("response");
        SyncFieldMapper.validateSpec(spec);
        assertThrows(
                IllegalArgumentException.class,
                () -> SyncFieldMapper.validateSpec(mapper.createObjectNode()));
    }

    @Test
    void coalesceUsesTheFirstPresentNonNullSource() {
        ArrayNode rules = mapper.createArrayNode();
        ObjectNode rule = mapper.createObjectNode().put("op", "coalesce").put("to", "result");
        rule.putArray("from").add("missing").add("fallback");
        rules.add(rule);

        ObjectNode out = SyncFieldMapper.apply("{\"fallback\":\"value\"}", rules);

        assertEquals("value", out.path("result").asText());
    }

    @Test
    void rejectsUnknownAndCaseVariantOperations() {
        ObjectNode spec = mapper.createObjectNode();
        ArrayNode request = spec.putArray("request");
        spec.putArray("response");
        request.add(mapper.createObjectNode().put("op", "COPY").put("from", "a").put("to", "b"));

        IllegalArgumentException error =
                assertThrows(
                        IllegalArgumentException.class, () -> SyncFieldMapper.validateSpec(spec));

        assertTrue(error.getMessage().contains("unknown mapping op: COPY"));
    }

    @Test
    void validatesOperationSpecificRequiredFields() {
        ObjectNode spec = mapper.createObjectNode();
        spec.putArray("response");

        spec.putArray("request").add(mapper.createObjectNode().put("op", "copy").put("to", "b"));
        assertThrows(IllegalArgumentException.class, () -> SyncFieldMapper.validateSpec(spec));

        spec.set(
                "request",
                mapper.createArrayNode()
                        .add(mapper.createObjectNode().put("op", "const").put("to", "b")));
        assertThrows(IllegalArgumentException.class, () -> SyncFieldMapper.validateSpec(spec));

        ObjectNode coalesce = mapper.createObjectNode().put("op", "coalesce");
        coalesce.putArray("from").add("a");
        spec.set("request", mapper.createArrayNode().add(coalesce));
        assertThrows(IllegalArgumentException.class, () -> SyncFieldMapper.validateSpec(spec));
    }
}
