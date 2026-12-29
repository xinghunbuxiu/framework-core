package io.framework.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpRestInvokerTest {
    private HttpServer server;
    private String baseUrl;
    private final AtomicReference<String> seenAuthorization = new AtomicReference<>();
    private final AtomicReference<String> seenBody = new AtomicReference<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/echo",
                exchange -> {
                    seenAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                    seenBody.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8));
                    byte[] response = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(201, response.length);
                    try (OutputStream output = exchange.getResponseBody()) {
                        output.write(response);
                    }
                });
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void postsWithAuthorizationFromCredential() {
        HttpRestCredential credential =
                HttpRestCredential.parse(
                        "{\"baseUrl\":\""
                                + baseUrl
                                + "\",\"authorizationHeader\":\"Bearer secret-token\"}");
        HttpRestInvoker.Result result =
                HttpRestInvoker.forLocalLoopbackTests()
                        .invoke(
                                credential,
                                "POST",
                                "/echo",
                                null,
                                Map.of("X-Trace", "1"),
                                "{\"n\":1}",
                                "application/json");

        assertEquals(201, result.statusCode());
        assertEquals("{\"ok\":true}", result.body());
        assertFalse(result.truncated());
        assertEquals("Bearer secret-token", seenAuthorization.get());
        assertEquals("{\"n\":1}", seenBody.get());
    }
}
