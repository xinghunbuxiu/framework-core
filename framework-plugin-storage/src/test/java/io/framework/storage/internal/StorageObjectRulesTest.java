package io.framework.storage.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class StorageObjectRulesTest {

    @Test
    void normalizesProviderAndContentValues() {
        assertThat(StorageObjectRules.requireProviderType(" s3 ")).isEqualTo("S3");
        assertThat(StorageObjectRules.requireContentType(" Application/JSON "))
                .isEqualTo("application/json");
        assertThat(
                        StorageObjectRules.configText(
                                "{\"endpoint\":\" https://s3.test \"}", "endpoint"))
                .isEqualTo("https://s3.test");
    }

    @Test
    void rejectsInvalidCredentialBindingAndJson() {
        assertThatThrownBy(() -> StorageObjectRules.validateCredentialBinding("S3", null, null))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(
                        () ->
                                StorageObjectRules.validateCredentialBinding(
                                        "LOCAL", "secret.ref", null))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> StorageObjectRules.configText("{broken", "endpoint"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void computesStableSha256() {
        assertThat(StorageObjectRules.sha256("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }
}
