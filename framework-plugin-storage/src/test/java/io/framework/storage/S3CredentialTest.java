package io.framework.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class S3CredentialTest {

    @Test
    void parsesAccessAndSecret() {
        var credentials = S3Credential.parse("{\"accessKey\":\"ak\",\"secretKey\":\"sk\"}");
        assertEquals("ak", credentials.accessKey());
        assertEquals("sk", credentials.secretKey());
    }

    @Test
    void rejectsMissingFields() {
        assertThrows(
                IllegalArgumentException.class, () -> S3Credential.parse("{\"accessKey\":\"ak\"}"));
    }
}
