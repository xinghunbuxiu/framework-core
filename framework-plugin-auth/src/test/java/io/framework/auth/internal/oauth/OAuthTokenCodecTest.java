package io.framework.auth.internal.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.jooq.JSONB;
import org.junit.jupiter.api.Test;

class OAuthTokenCodecTest {
    private final OAuthTokenCodec codec = new OAuthTokenCodec(new ObjectMapper());

    @Test
    void hashesAndComputesPkceChallenge() {
        assertThat(codec.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assertThat(codec.pkceChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
                .isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
    }

    @Test
    void validatesVerifierAndRoundTripsScopes() {
        assertThat(codec.validVerifier("a".repeat(43))).isTrue();
        assertThat(codec.validVerifier("too-short")).isFalse();
        String json = codec.json(List.of("read", "write"));
        assertThat(codec.readScopes(JSONB.valueOf(json))).containsExactly("read", "write");
    }

    @Test
    void rejectsInvalidStoredScopes() {
        assertThatThrownBy(() -> codec.readScopes(JSONB.valueOf("not-json")))
                .isInstanceOf(IllegalStateException.class);
    }
}
