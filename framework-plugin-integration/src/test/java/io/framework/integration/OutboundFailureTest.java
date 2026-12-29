package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import org.junit.jupiter.api.Test;

class OutboundFailureTest {
    @Test
    void classifiesHttpStatuses() {
        assertEquals(OutboundFailure.Kind.RATE_LIMITED, OutboundFailure.fromHttpStatus(429));
        assertEquals(OutboundFailure.Kind.UPSTREAM_5XX, OutboundFailure.fromHttpStatus(503));
        assertEquals(OutboundFailure.Kind.UPSTREAM_4XX, OutboundFailure.fromHttpStatus(404));
        assertEquals(OutboundFailure.Kind.UPSTREAM_OTHER, OutboundFailure.fromHttpStatus(302));
    }

    @Test
    void classifiesThrowables() {
        assertEquals(
                OutboundFailure.Kind.TIMEOUT,
                OutboundFailure.fromThrowable(new HttpTimeoutException("timed out")));
        assertEquals(
                OutboundFailure.Kind.DNS,
                OutboundFailure.fromThrowable(new UnknownHostException("x.example")));
        assertEquals(
                OutboundFailure.Kind.NETWORK,
                OutboundFailure.fromThrowable(new ConnectException("refused")));
        assertEquals(
                OutboundFailure.Kind.INTERRUPTED,
                OutboundFailure.fromThrowable(new InterruptedException("stop")));
        assertEquals(
                OutboundFailure.Kind.INVOKE,
                OutboundFailure.fromThrowable(new RuntimeException("other")));
    }

    @Test
    void redactsBearerAndAbsoluteUri() {
        String scrubbed =
                OutboundFailure.redact(
                        "failed https://partner.example/x?token=1 with Bearer super-secret");
        assertFalse(scrubbed.contains("super-secret"));
        assertFalse(scrubbed.contains("https://"));
        assertTrue(scrubbed.contains("Bearer ***"));
        assertTrue(
                OutboundFailure.message(OutboundFailure.Kind.TIMEOUT, scrubbed)
                        .startsWith("http.rest[TIMEOUT]:"));
    }
}
