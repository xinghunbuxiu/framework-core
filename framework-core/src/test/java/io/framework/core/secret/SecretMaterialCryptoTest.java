package io.framework.core.secret;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecretMaterialCryptoTest {
    private static final String MASTER_KEY =
        Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void roundTripsPlaintextWithConfiguredKey() {
        SecretMaterialCrypto crypto = new SecretMaterialCrypto(MASTER_KEY, "v1");
        SecretMaterialCrypto.Sealed sealed = crypto.seal("integration-token-value");
        assertThat(sealed.byteLength()).isEqualTo("integration-token-value".length());
        assertThat(sealed.contentSha256()).hasSize(64);
        assertThat(crypto.open(sealed.cipherB64(), sealed.nonceB64())).isEqualTo("integration-token-value");
    }

    @Test
    void rejectsMissingMasterKey() {
        assertThatThrownBy(() -> new SecretMaterialCrypto("", "v1"))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("master-key is required");
    }
}
