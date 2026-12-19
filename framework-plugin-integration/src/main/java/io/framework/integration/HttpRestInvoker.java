package io.framework.integration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * http.rest 外呼执行器。超时与重定向策略固定，禁止跟随跳转。
 */
final class HttpRestInvoker {
    static final int MAX_BODY_CHARS = 65_536;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Set<String> METHODS =
        Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> FORBIDDEN_REQUEST_HEADERS = Set.of(
        "authorization", "host", "content-length", "connection", "transfer-encoding"
    );

    private final HttpClient client;

    HttpRestInvoker() {
        this(HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build());
    }

    HttpRestInvoker(HttpClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    Result invoke(HttpRestCredential credential, String method, String path,
                  Map<String, String> query, Map<String, String> headers,
                  String body, String contentType) {
        String normalizedMethod = requireMethod(method);
        URI target = credential.resolve(path, query);
        HttpRequest.Builder builder = HttpRequest.newBuilder(target).timeout(TIMEOUT);
        if (credential.authorizationHeader() != null)
            builder.header("Authorization", credential.authorizationHeader());
        if (headers != null) {
            for (var entry : headers.entrySet()) {
                String name = requireHeaderName(entry.getKey());
                if (FORBIDDEN_REQUEST_HEADERS.contains(name.toLowerCase(Locale.ROOT)))
                    throw new IllegalArgumentException("Request header is not allowed: " + name);
                if (entry.getValue() == null)
                    throw new IllegalArgumentException("Request header value is required: " + name);
                builder.header(name, entry.getValue());
            }
        }
        HttpRequest.BodyPublisher publisher;
        if (body == null || body.isEmpty()) {
            if (normalizedMethod.equals("GET") || normalizedMethod.equals("DELETE"))
                publisher = HttpRequest.BodyPublishers.noBody();
            else
                publisher = HttpRequest.BodyPublishers.noBody();
        } else {
            publisher = HttpRequest.BodyPublishers.ofString(body);
            String type = contentType == null || contentType.isBlank()
                ? "application/json; charset=utf-8"
                : contentType;
            builder.header("Content-Type", type);
        }
        builder.method(normalizedMethod, publisher);

        long started = System.nanoTime();
        try {
            HttpResponse<String> response = client.send(builder.build(),
                HttpResponse.BodyHandlers.ofString());
            long elapsed = (System.nanoTime() - started) / 1_000_000L;
            String responseBody = response.body() == null ? "" : response.body();
            boolean truncated = responseBody.length() > MAX_BODY_CHARS;
            if (truncated)
                responseBody = responseBody.substring(0, MAX_BODY_CHARS);
            String responseType = response.headers().firstValue("content-type").orElse(null);
            return new Result(response.statusCode(), responseType, responseBody, truncated, elapsed);
        } catch (IOException exception) {
            throw new IllegalStateException("http.rest invoke failed: " + exception.getMessage(), exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("http.rest invoke interrupted", exception);
        }
    }

    private static String requireMethod(String method) {
        if (method == null || method.isBlank())
            throw new IllegalArgumentException("method is required");
        String normalized = method.trim().toUpperCase(Locale.ROOT);
        if (!METHODS.contains(normalized))
            throw new IllegalArgumentException("Unsupported HTTP method");
        return normalized;
    }

    private static String requireHeaderName(String name) {
        if (name == null || name.isBlank())
            throw new IllegalArgumentException("header name is required");
        return name.trim();
    }

    record Result(int statusCode, String contentType, String body, boolean truncated, long elapsedMillis) {}
}
