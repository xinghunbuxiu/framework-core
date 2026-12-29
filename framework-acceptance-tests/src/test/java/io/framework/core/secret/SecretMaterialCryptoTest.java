package io.framework.core.secret;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class SecretMaterialCryptoTest {
    private static final byte[] KEY_V1 = new byte[32];
    private static final byte[] KEY_V2;

    static {
        KEY_V2 = new byte[32];
        KEY_V2[0] = 1;
    }

    @Test
    void roundTripsPlaintextWithActiveKeyVersion() {
        SecretMaterialCrypto crypto =
                new SecretMaterialCrypto(SecretMaterialKeyRing.of("v1", KEY_V1, Map.of()));
        SecretMaterialCrypto.Sealed sealed = crypto.seal("integration-token-value");
        assertThat(sealed.keyVersion()).isEqualTo("v1");
        assertThat(sealed.byteLength()).isEqualTo("integration-token-value".length());
        assertThat(sealed.contentSha256()).hasSize(64);
        assertThat(crypto.open(sealed.cipherB64(), sealed.nonceB64(), "v1"))
                .isEqualTo("integration-token-value");
    }

    @Test
    void decryptsHistoricalCiphertextByStoredKeyVersion() {
        SecretMaterialCrypto legacy =
                new SecretMaterialCrypto(SecretMaterialKeyRing.of("v1", KEY_V1, Map.of()));
        SecretMaterialCrypto.Sealed sealed = legacy.seal("legacy-secret");

        SecretMaterialCrypto rotated =
                new SecretMaterialCrypto(
                        SecretMaterialKeyRing.of("v2", KEY_V2, Map.of("v1", KEY_V1)));
        assertThat(rotated.open(sealed.cipherB64(), sealed.nonceB64(), "v1"))
                .isEqualTo("legacy-secret");
        assertThat(rotated.seal("new-write").keyVersion()).isEqualTo("v2");
    }

    @Test
    void unknownKeyVersionFailsClosed() {
        SecretMaterialCrypto crypto =
                new SecretMaterialCrypto(SecretMaterialKeyRing.of("v1", KEY_V1, Map.of()));
        SecretMaterialCrypto.Sealed sealed = crypto.seal("x");
        assertThatThrownBy(() -> crypto.open(sealed.cipherB64(), sealed.nonceB64(), "v99"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Unknown secret material keyVersion");
    }

    @Test
    void wrongKeyForVersionFailsClosed() {
        SecretMaterialCrypto writer =
                new SecretMaterialCrypto(SecretMaterialKeyRing.of("v1", KEY_V1, Map.of()));
        SecretMaterialCrypto.Sealed sealed = writer.seal("x");
        SecretMaterialCrypto wrongRing =
                new SecretMaterialCrypto(SecretMaterialKeyRing.of("v1", KEY_V2, Map.of()));
        assertThatThrownBy(() -> wrongRing.open(sealed.cipherB64(), sealed.nonceB64(), "v1"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Secret material decryption failed");
    }

    @Test
    void rejectsMissingMasterKeyInProperties() {
        SecretMaterialProperties properties = new SecretMaterialProperties();
        properties.setKeyVersion("v1");
        assertThatThrownBy(() -> SecretMaterialKeyRing.from(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("master-key is required");
    }

    @Test
    void previousKeysMustNotRepeatActiveVersion() {
        SecretMaterialProperties properties = new SecretMaterialProperties();
        properties.setMasterKey(Base64.getEncoder().encodeToString(KEY_V2));
        properties.setKeyVersion("v2");
        properties.setPreviousKeys(Map.of("v2", Base64.getEncoder().encodeToString(KEY_V1)));
        assertThatThrownBy(() -> SecretMaterialKeyRing.from(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("must not repeat the active key-version");
    }
}
