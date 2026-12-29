package io.framework.integration.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class IntegrationConnectionRulesTest {

    @Test
    void normalizesProtocolValues() {
        assertThat(IntegrationConnectionRules.requireConnectorId(" Demo.S3 ")).isEqualTo("demo.s3");
        assertThat(IntegrationConnectionRules.requireDirection(" inbound ")).isEqualTo("INBOUND");
        assertThat(IntegrationConnectionRules.requireHttpMethod(" patch ")).isEqualTo("PATCH");
        assertThat(IntegrationConnectionRules.requireHttpPath(" /v1/items "))
                .isEqualTo("/v1/items");
    }

    @Test
    void rejectsAbsoluteAndTraversalPaths() {
        assertThatThrownBy(() -> IntegrationConnectionRules.requireHttpPath("https://host/path"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> IntegrationConnectionRules.requireHttpPath("/v1/../secret"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void requiresJsonObjectShape() {
        assertThat(IntegrationConnectionRules.normalizeConfigJson(null)).isEqualTo("{}");
        assertThatThrownBy(() -> IntegrationConnectionRules.requireResponseObject("[]"))
                .isInstanceOf(ResponseStatusException.class);
    }
}
