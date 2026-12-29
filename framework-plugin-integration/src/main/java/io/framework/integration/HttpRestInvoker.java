package io.framework.integration;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** http.rest 外呼执行器。超时与重定向策略固定，禁止跟随跳转； 出站前校验 DNS/IP；响应体流式硬限制。 */
final class HttpRestInvoker {
    static final int MAX_BODY_CHARS = 65_536;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> FORBIDDEN_REQUEST_HEADERS =
            Set.of("authorization", "host", "content-length", "connection", "transfer-encoding");

    private final HttpClient client;
    private final OutboundUrlGuard outboundGuard;

    HttpRestInvoker() {
        this(
                HttpClient.newBuilder()
                        .connectTimeout(TIMEOUT)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                new OutboundUrlGuard());
    }

    HttpRestInvoker(HttpClient client) {
        this(client, new OutboundUrlGuard());
    }

    HttpRestInvoker(HttpClient client, OutboundUrlGuard outboundGuard) {
        this.client = Objects.requireNonNull(client, "client");
        this.outboundGuard = Objects.requireNonNull(outboundGuard, "outboundGuard");
    }

    /** 本地 HttpServer 集成测试：允许 loopback，生产路径不得使用。 */
    static HttpRestInvoker forLocalLoopbackTests() {
        return new HttpRestInvoker(
                HttpClient.newBuilder()
                        .connectTimeout(TIMEOUT)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build(),
                OutboundUrlGuard.allowingLoopbackForTests());
    }

    Result invoke(
            HttpRestCredential credential,
            String method,
            String path,
            Map<String, String> query,
            Map<String, String> headers,
            String body,
            String contentType) {
        String normalizedMethod = requireMethod(method);
        URI target = credential.resolve(path, query);
        outboundGuard.assertSafe(target);
        // 二次解析：降低 DNS rebinding 窗口（仍非 TLS IP pinning）。
        outboundGuard.assertSafe(target);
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
            publisher = HttpRequest.BodyPublishers.noBody();
        } else {
            if (body.length() > MAX_BODY_CHARS)
                throw new IllegalArgumentException(
                        "Request body exceeds " + MAX_BODY_CHARS + " characters");
            publisher = HttpRequest.BodyPublishers.ofString(body);
            String type =
                    contentType == null || contentType.isBlank()
                            ? "application/json; charset=utf-8"
                            : contentType;
            builder.header("Content-Type", type);
        }
        builder.method(normalizedMethod, publisher);

        long started = System.nanoTime();
        try {
            HttpResponse<InputStream> response =
                    client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            LimitedBody limited = readLimitedBody(response.body());
            long elapsed = (System.nanoTime() - started) / 1_000_000L;
            String responseType = response.headers().firstValue("content-type").orElse(null);
            return new Result(
                    response.statusCode(),
                    responseType,
                    limited.text(),
                    limited.truncated(),
                    elapsed);
        } catch (IOException exception) {
            OutboundFailure.Kind kind = OutboundFailure.fromThrowable(exception);
            throw new IllegalStateException(
                    OutboundFailure.message(kind, exception.getMessage()), exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    OutboundFailure.message(OutboundFailure.Kind.INTERRUPTED, "interrupted"),
                    exception);
        }
    }

    static LimitedBody readLimitedBody(InputStream stream) throws IOException {
        if (stream == null) return new LimitedBody("", false);
        StringBuilder text = new StringBuilder();
        boolean truncated = false;
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            char[] buffer = new char[4_096];
            int read;
            while ((read = reader.read(buffer)) >= 0) {
                if (text.length() >= MAX_BODY_CHARS) {
                    truncated = true;
                    break;
                }
                int room = MAX_BODY_CHARS - text.length();
                if (read <= room) {
                    text.append(buffer, 0, read);
                } else {
                    text.append(buffer, 0, room);
                    truncated = true;
                    break;
                }
            }
            if (truncated) {
                // 丢弃剩余字节，避免把超大响应完整缓冲进内存。
                char[] drain = new char[4_096];
                while (reader.read(drain) >= 0) {
                    // intentionally discarded
                }
            }
        }
        return new LimitedBody(text.toString(), truncated);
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

    record LimitedBody(String text, boolean truncated) {}

    record Result(
            int statusCode,
            String contentType,
            String body,
            boolean truncated,
            long elapsedMillis) {}
}
