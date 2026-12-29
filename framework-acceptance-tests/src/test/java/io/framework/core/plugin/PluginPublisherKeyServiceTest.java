package io.framework.core.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class PluginPublisherKeyServiceTest {

    @Test
    void requireParsablePublicKeyAcceptsValidEd25519() throws Exception {
        String encoded = PluginReleaseManifestSignature.publicKeyBase64(newPair().getPublic());
        assertThat(PluginPublisherKeyService.requireParsablePublicKey(encoded)).isEqualTo(encoded);
    }

    @Test
    void requireParsablePublicKeyRejectsGarbage() {
        assertThatThrownBy(() -> PluginPublisherKeyService.requireParsablePublicKey("not-a-key"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid");
    }

    @Test
    @SuppressWarnings("unchecked")
    void mergeTrustKeysDedupesConfigAndDatabase() throws Exception {
        KeyPair shared = newPair();
        KeyPair onlyDb = newPair();
        String sharedB64 = PluginReleaseManifestSignature.publicKeyBase64(shared.getPublic());
        PluginPublisherKeyService service = mock(PluginPublisherKeyService.class);
        when(service.listActivePublicKeys())
                .thenReturn(List.of(shared.getPublic(), onlyDb.getPublic()));
        ObjectProvider<PluginPublisherKeyService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(service);

        List<PublicKey> merged =
                PluginRuntimeRecoveryConfiguration.mergeTrustKeys(
                        List.of(shared.getPublic()), provider);
        assertThat(merged).hasSize(2);
        assertThat(PluginReleaseManifestSignature.publicKeyBase64(merged.get(0)))
                .isEqualTo(sharedB64);
        assertThat(PluginReleaseManifestSignature.publicKeyBase64(merged.get(1)))
                .isEqualTo(PluginReleaseManifestSignature.publicKeyBase64(onlyDb.getPublic()));
    }

    private static KeyPair newPair() throws Exception {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }
}
