package io.framework.organization.internal;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrganizationCodesTest {

    @Test
    void normalizesKind() {
        assertThat(OrganizationCodes.requireKind("merchant")).isEqualTo("MERCHANT");
        assertThat(OrganizationCodes.requireKind("central_warehouse"))
            .isEqualTo("CENTRAL_WAREHOUSE");
        assertThat(OrganizationCodes.requireKind("central_kitchen"))
            .isEqualTo("CENTRAL_KITCHEN");
    }

    @Test
    void rejectsUnknownKind() {
        assertThatThrownBy(() -> OrganizationCodes.requireKind("TENANT"))
            .isInstanceOf(ResponseStatusException.class);
    }
}
