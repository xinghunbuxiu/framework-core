package io.framework.payment.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * WeChat v2 wire encoding, existing signature implementation, merchant TLS setup and HTTP
 * transport. Business trade-state interpretation remains with the channel support.
 */
final class WechatPayV2Protocol {

    WechatPayV2Protocol(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    static final String RESPONSE_SUCCESS = "SUCCESS";

    static final String PARAM_SIGN = "sign";

    static final Pattern XML_TAG =
            Pattern.compile("<(\\w+)><!\\[CDATA\\[(.*?)]]></\\1>|<(\\w+)>([^<]*)</\\3>");

    static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient httpClient;

    static String signMd5(TreeMap<String, String> params, String apiKey) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null || e.getValue().isBlank() || PARAM_SIGN.equals(e.getKey()))
                continue;
            sb.append(e.getKey()).append('=').append(e.getValue()).append('&');
        }
        sb.append("key=").append(apiKey);
        return md5Hex(sb.toString()).toUpperCase(Locale.ROOT);
    }

    static String toXml(Map<String, String> params) {
        StringBuilder sb = new StringBuilder("<xml>");
        for (Map.Entry<String, String> e : params.entrySet()) {
            sb.append('<')
                    .append(e.getKey())
                    .append('>')
                    .append("<![CDATA[")
                    .append(e.getValue() == null ? "" : e.getValue())
                    .append("]]>")
                    .append("</")
                    .append(e.getKey())
                    .append('>');
        }
        return sb.append("</xml>").toString();
    }

    static Map<String, String> parseXml(String xml) {
        Map<String, String> map = new HashMap<>();
        Matcher matcher = XML_TAG.matcher(xml);
        while (matcher.find()) {
            if (matcher.group(1) != null) map.put(matcher.group(1), matcher.group(2));
            else map.put(matcher.group(3), matcher.group(4));
        }
        return map;
    }

    Map<String, String> postXml(String url, String xml) {
        return postXml(httpClient, url, xml);
    }

    Map<String, String> postXml(HttpClient client, String url, String xml) {
        return parseXml(postXmlRaw(client, url, xml));
    }

    String postXmlRaw(String url, String xml) {
        return postXmlRaw(httpClient, url, xml);
    }

    String postXmlRaw(HttpClient client, String url, String xml) {
        try {
            HttpRequest request =
                    HttpRequest.newBuilder(URI.create(url))
                            .timeout(Duration.ofSeconds(60))
                            .header("Content-Type", "text/xml; charset=UTF-8")
                            .POST(HttpRequest.BodyPublishers.ofString(xml, StandardCharsets.UTF_8))
                            .build();
            HttpResponse<String> response =
                    client.send(
                            request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new IllegalStateException("WeChat HTTP " + response.statusCode());
            return response.body() == null ? "" : response.body();
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("WeChat HTTP call failed: " + ex.getMessage(), ex);
        }
    }

    static HttpClient httpClientWithMerchantCert(String materialJson) {
        try {
            JsonNode root = MAPPER.readTree(materialJson);
            String certPem = text(root, "certPem");
            String keyPem = text(root, "keyPem");
            require(certPem, "certPem");
            require(keyPem, "keyPem");
            CertificateFactory factory = CertificateFactory.getInstance("X.509");
            X509Certificate certificate =
                    (X509Certificate)
                            factory.generateCertificate(
                                    new ByteArrayInputStream(
                                            certPem.getBytes(StandardCharsets.UTF_8)));
            PrivateKey privateKey = loadPkcs8PrivateKey(keyPem);
            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            keyStore.load(null, null);
            keyStore.setKeyEntry(
                    "wechat", privateKey, new char[0], new Certificate[] {certificate});
            KeyManagerFactory kmf =
                    KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(keyStore, new char[0]);
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(kmf.getKeyManagers(), null, null);
            return HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .sslContext(ssl)
                    .build();
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException(
                    "Invalid WeChat merchant cert material (expect JSON certPem/keyPem): "
                            + ex.getMessage(),
                    ex);
        }
    }

    static PrivateKey loadPkcs8PrivateKey(String pem) throws Exception {
        String normalized =
                pem.replace("-----BEGIN PRIVATE KEY-----", "")
                        .replace("-----END PRIVATE KEY-----", "")
                        .replace("-----BEGIN RSA PRIVATE KEY-----", "")
                        .replace("-----END RSA PRIVATE KEY-----", "")
                        .replaceAll("\\s", "");
        byte[] encoded = Base64.getDecoder().decode(normalized);
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(encoded));
        } catch (Exception privateKeyFailure) {
            return KeyFactory.getInstance("RSA")
                    .generatePrivate(
                            new PKCS8EncodedKeySpec(
                                    AlipayOpenApiSupport.wrapPkcs1ToPkcs8(encoded)));
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    static void requireWechatSuccess(Map<String, String> response, String message) {
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("return_code", "")))
            throw new IllegalStateException(
                    message + ": " + response.getOrDefault("return_msg", "return_code"));
        if (!RESPONSE_SUCCESS.equalsIgnoreCase(response.getOrDefault("result_code", "")))
            throw new IllegalStateException(
                    message
                            + ": "
                            + response.getOrDefault(
                                    "err_code_des",
                                    response.getOrDefault("err_code", "result_code")));
    }

    static String md5Hex(String raw) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("MD5").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static void require(String value, String name) {
        if (value == null || value.isBlank())
            throw new IllegalArgumentException(name + " is required");
    }

    static String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }
}
