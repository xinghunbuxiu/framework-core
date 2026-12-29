package io.framework.core.node;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class NodeRelationRuleValidatorTest {
    private NodeRelationRuleValidator validator;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        validator = new NodeRelationRuleValidator(objectMapper, new NodeSchemaValidator());
    }

    @Test
    void acceptsCompleteVersionTwoContract() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {
              "schemaVersion": 2,
              "outgoing": [{
                "type": "APP.REQUESTS",
                "targetTypes": ["SYS/RESOURCE"],
                "cardinality": "MANY_TO_MANY",
                "uniqueness": "GLOBAL",
                "allowSelf": false,
                "acyclic": false, "declarerPolicy": "PLATFORM_ONLY",
                "attributesSchema": {
                  "type": "object",
                  "properties": {"actionId": {"type": "string"}},
                  "required": ["actionId"],
                  "additionalProperties": false
                }
              }]
            }
            """);
        assertThatCode(() -> validator.validate(rules)).doesNotThrowAnyException();
    }

    @Test
    void acceptsVersionTwoWithExplicitDeclarerPolicy() throws Exception {
        var rules =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[
              {"type":"APP.REQUESTS_ACTION","targetTypes":["SYS/RESOURCE"],
               "cardinality":"MANY_TO_MANY","uniqueness":"GLOBAL",
               "allowSelf":false,"acyclic":false,"declarerPolicy":"SOURCE_OWNER"}
            ]}
            """);
        assertThatCode(() -> validator.validate(rules)).doesNotThrowAnyException();
    }

    @Test
    void rejectsVersionTwoWithoutDeclarerPolicyOrWithUnknownPolicy() throws Exception {
        var missing =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[
              {"type":"APP.REQUESTS_ACTION","targetTypes":[],"cardinality":"MANY_TO_MANY",
               "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false}
            ]}
            """);
        var unknown =
                objectMapper.readTree(
                        """
            {"schemaVersion":2,"outgoing":[
              {"type":"APP.REQUESTS_ACTION","targetTypes":[],"cardinality":"MANY_TO_MANY",
               "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"ANY_ACTIVE_NODE"}
            ]}
            """);
        assertThatThrownBy(() -> validator.validate(missing))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> validator.validate(unknown))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void rejectsUnversionedOrIncompleteRules() throws Exception {
        var unversioned = objectMapper.readTree("{\"outgoing\":[]}");
        var legacyV1 = objectMapper.readTree("{\"schemaVersion\":1,\"outgoing\":[]}");
        var incomplete =
                objectMapper.readTree(
                        """
            {"schemaVersion":1,"outgoing":[{"type":"USES","targetTypes":[]}]}
            """);

        assertThatThrownBy(() -> validator.validate(unversioned))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> validator.validate(legacyV1))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> validator.validate(incomplete))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void rejectsDuplicateRelationTypes() throws Exception {
        var duplicate =
                objectMapper.readTree(
                        """
            {
              "schemaVersion": 2,
              "outgoing": [
                {"type":"USES","targetTypes":[],"cardinality":"MANY_TO_MANY",
                 "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"},
                {"type":"USES","targetTypes":[],"cardinality":"MANY_TO_MANY",
                 "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY"}
              ]
            }
            """);
        assertThatThrownBy(() -> validator.validate(duplicate))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Duplicate outgoing relation type");
    }

    @Test
    void rejectsInvalidNestedAttributesSchema() throws Exception {
        var invalid =
                objectMapper.readTree(
                        """
            {
              "schemaVersion": 2,
              "outgoing": [{
                "type":"USES","targetTypes":[],"cardinality":"MANY_TO_MANY",
                "uniqueness":"GLOBAL","allowSelf":false,"acyclic":false,"declarerPolicy":"PLATFORM_ONLY",
                "attributesSchema":{"type":"not-a-json-schema-type"}
              }]
            }
            """);
        assertThatThrownBy(() -> validator.validate(invalid))
                .isInstanceOf(ResponseStatusException.class);
    }
}
