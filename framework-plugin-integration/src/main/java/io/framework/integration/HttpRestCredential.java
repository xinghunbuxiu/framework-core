package io.framework.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** http.rest 连接凭证：由 Secret 明文 JSON 解析，不得经 Gate 回传。 */
final class HttpRestCredential {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ROOT_PATH = "/";
    private static final String PARENT_PATH_SEGMENT = "..";
    private static final Set<String> HTTP_SCHEMES = Set.of("http", "https");

    private final URI baseUrl;
    private final String authorizationHeader;
    private final String webhookHmacSecret;

    private HttpRestCredential(URI baseUrl, String authorizationHeader, String webhookHmacSecret) {
        this.baseUrl = baseUrl;
        this.authorizationHeader = authorizationHeader;
        this.webhookHmacSecret = webhookHmacSecret;
    }

    static HttpRestCredential parse(String plaintext) {
        if (plaintext == null || plaintext.isBlank())
            throw new IllegalArgumentException("http.rest credential plaintext is required");
        CredentialJson json;
        try {
            json = MAPPER.readValue(plaintext, CredentialJson.class);
        } catch (Exception exception) {
            throw new IllegalArgumentException(
                    "http.rest credential must be JSON object", exception);
        }
        if (json.baseUrl() == null || json.baseUrl().isBlank())
            throw new IllegalArgumentException("http.rest credential.baseUrl is required");
        URI base;
        try {
            base = URI.create(json.baseUrl().trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "http.rest credential.baseUrl is not a valid URI", exception);
        }
        if (base.getScheme() == null || base.getHost() == null || base.getHost().isBlank())
            throw new IllegalArgumentException(
                    "http.rest credential.baseUrl must be absolute with host");
        String scheme = base.getScheme().toLowerCase(Locale.ROOT);
        if (!HTTP_SCHEMES.contains(scheme))
            throw new IllegalArgumentException(
                    "http.rest credential.baseUrl scheme must be http or https");
        if (base.getRawUserInfo() != null)
            throw new IllegalArgumentException(
                    "http.rest credential.baseUrl must not include userinfo");
        String auth = json.authorizationHeader();
        if (auth != null && auth.isBlank()) auth = null;
        String webhookSecret = json.webhookHmacSecret();
        if (webhookSecret != null && webhookSecret.isBlank()) webhookSecret = null;
        return new HttpRestCredential(base.normalize(), auth, webhookSecret);
    }

    URI baseUrl() {
        return baseUrl;
    }

    String authorizationHeader() {
        return authorizationHeader;
    }

    /** 可选；存在时 webhook.accept 必须带合法 HMAC（ADR-0108）。 */
    String webhookHmacSecret() {
        return webhookHmacSecret;
    }

    URI resolve(String path, java.util.Map<String, String> query) {
        Objects.requireNonNull(path, "path");
        if (!path.startsWith("/")) throw new IllegalArgumentException("path must start with /");
        if (path.contains("://") || path.startsWith("//"))
            throw new IllegalArgumentException("path must not include a scheme or authority");
        for (String segment : path.split("/")) {
            if (PARENT_PATH_SEGMENT.equals(segment))
                throw new IllegalArgumentException("path must not contain .. segments");
        }
        String basePath = baseUrl.getRawPath();
        if (basePath == null || basePath.isEmpty() || ROOT_PATH.equals(basePath)) basePath = "";
        else if (basePath.endsWith("/")) basePath = basePath.substring(0, basePath.length() - 1);
        String combinedPath = basePath + path;
        StringBuilder target =
                new StringBuilder()
                        .append(baseUrl.getScheme())
                        .append("://")
                        .append(baseUrl.getRawAuthority())
                        .append(combinedPath);
        if (query != null && !query.isEmpty()) {
            boolean first = true;
            for (var entry : query.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank())
                    throw new IllegalArgumentException("query key is required");
                if (entry.getValue() == null)
                    throw new IllegalArgumentException("query value is required");
                target.append(first ? '?' : '&');
                first = false;
                target.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
            }
        }
        return URI.create(target.toString());
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }

    private record CredentialJson(
            String baseUrl, String authorizationHeader, String webhookHmacSecret) {}
}
