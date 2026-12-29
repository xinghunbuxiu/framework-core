package io.framework.payment.internal;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

/**
 * Alipay protocol encoding, existing signature implementation, key loading and HTTP transport.
 * Business trade-state interpretation remains with the channel support.
 */
final class AlipayProtocol {

    AlipayProtocol(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    static final String RESPONSE_CODE_SUCCESS = "10000";

    static final String PARAM_SIGN = "sign";

    static final String PARAM_SIGN_TYPE = "sign_type";

    static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient httpClient;

    static String toOrderString(TreeMap<String, String> params) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) continue;
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }
        return sb.toString();
    }

    static String signContent(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        new TreeMap<>(params)
                .forEach(
                        (key, value) -> {
                            if (PARAM_SIGN.equals(key)
                                    || PARAM_SIGN_TYPE.equals(key)
                                    || value == null
                                    || value.isEmpty()) return;
                            if (sb.length() > 0) sb.append('&');
                            sb.append(key).append('=').append(value);
                        });
        return sb.toString();
    }

    static Map<String, String> parseForm(String body) {
        Map<String, String> params = new TreeMap<>();
        for (String pair : body.trim().split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String key = decode(eq < 0 ? pair : pair.substring(0, eq));
            String value = eq < 0 ? "" : decode(pair.substring(eq + 1));
            if (!key.isEmpty()) params.put(key, value);
        }
        return params;
    }

    static String signRsa2(TreeMap<String, String> params, String privateKeyMaterial) {
        String content = signContent(params);
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(loadPrivateKey(privateKeyMaterial));
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Alipay RSA2 sign failed: " + ex.getMessage(), ex);
        }
    }

    static boolean verifyRsa2(String content, String signBase64, String publicKeyMaterial) {
        try {
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initVerify(loadPublicKey(publicKeyMaterial));
            signature.update(content.getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(signBase64));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            return false;
        }
    }

    static String formatYuan(long amountMinor) {
        return BigDecimal.valueOf(amountMinor, 2).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    static long parseYuanToMinor(String yuan) {
        if (yuan == null || yuan.isBlank())
            throw new IllegalArgumentException("yuan amount is required");
        try {
            BigDecimal value = new BigDecimal(yuan.trim()).setScale(2, RoundingMode.UNNECESSARY);
            if (value.signum() <= 0) throw new IllegalArgumentException("yuan amount must be > 0");
            return value.movePointRight(2).longValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid yuan amount: " + yuan, exception);
        }
    }

    static PrivateKey loadPrivateKey(String material) {
        byte[] decoded = decodeKeyBytes(material, "PRIVATE KEY", "RSA PRIVATE KEY");
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(decoded));
        } catch (GeneralSecurityException privateKeyFailure) {
            try {
                return KeyFactory.getInstance("RSA")
                        .generatePrivate(new PKCS8EncodedKeySpec(wrapPkcs1ToPkcs8(decoded)));
            } catch (GeneralSecurityException wrappedKeyFailure) {
                throw new IllegalArgumentException(
                        "Invalid Alipay app private key: " + wrappedKeyFailure.getMessage(),
                        wrappedKeyFailure);
            }
        }
    }

    static PublicKey loadPublicKey(String material) {
        byte[] decoded = decodeKeyBytes(material, "PUBLIC KEY", "RSA PUBLIC KEY");
        try {
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decoded));
        } catch (GeneralSecurityException ex) {
            throw new IllegalArgumentException("Invalid Alipay public key: " + ex.getMessage(), ex);
        }
    }

    JsonNode postForm(String url, TreeMap<String, String> params) {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (body.length() > 0) body.append('&');
            body.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(
                            URLEncoder.encode(
                                    e.getValue() == null ? "" : e.getValue(),
                                    StandardCharsets.UTF_8));
        }
        try {
            HttpRequest request =
                    HttpRequest.newBuilder(URI.create(url))
                            .timeout(Duration.ofSeconds(20))
                            .header(
                                    "Content-Type",
                                    "application/x-www-form-urlencoded;charset=UTF-8")
                            .POST(
                                    HttpRequest.BodyPublishers.ofString(
                                            body.toString(), StandardCharsets.UTF_8))
                            .build();
            HttpResponse<String> response =
                    httpClient.send(
                            request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new IllegalStateException("Alipay HTTP " + response.statusCode());
            return MAPPER.readTree(response.body());
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("Alipay HTTP call failed: " + ex.getMessage(), ex);
        }
    }

    static void requireAlipaySuccess(JsonNode response, String message) {
        if (response == null || response.isNull())
            throw new IllegalStateException(message + ": empty response");
        String subCode = text(response, "sub_code");
        if (subCode != null && !subCode.isBlank()) {
            String detail =
                    blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), subCode));
            throw new IllegalStateException(message + ": " + detail);
        }
        String code = text(response, "code");
        if (code != null && !code.isBlank() && !RESPONSE_CODE_SUCCESS.equals(code)) {
            String detail =
                    blankTo(text(response, "sub_msg"), blankTo(text(response, "msg"), code));
            throw new IllegalStateException(message + ": " + detail);
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    static boolean isSuccessfulResponse(String code, String subCode) {
        return (subCode == null || subCode.isBlank())
                && (code == null || code.isBlank() || RESPONSE_CODE_SUCCESS.equals(code));
    }

    static byte[] decodeKeyBytes(String material, String... pemLabels) {
        require(material, "keyMaterial");
        String trimmed = material.trim();
        if (trimmed.contains("BEGIN")) {
            for (String label : pemLabels) {
                String begin = "-----BEGIN " + label + "-----";
                String end = "-----END " + label + "-----";
                int start = trimmed.indexOf(begin);
                int stop = trimmed.indexOf(end);
                if (start >= 0 && stop > start) {
                    String b64 =
                            trimmed.substring(start + begin.length(), stop).replaceAll("\\s+", "");
                    return Base64.getDecoder().decode(b64);
                }
            }
            throw new IllegalArgumentException("Unsupported PEM key label");
        }
        return Base64.getDecoder().decode(trimmed.replaceAll("\\s+", ""));
    }

    /** 将 PKCS#1 RSAPrivateKey DER 包进 PKCS#8 PrivateKeyInfo（无第三方库）。 */
    static byte[] wrapPkcs1ToPkcs8(byte[] pkcs1) {
        byte[] version = {0x02, 0x01, 0x00};
        byte[] algorithm = {
            0x30,
            0x0d,
            0x06,
            0x09,
            0x2a,
            (byte) 0x86,
            0x48,
            (byte) 0x86,
            (byte) 0xf7,
            0x0d,
            0x01,
            0x01,
            0x01,
            0x05,
            0x00
        };
        byte[] octet = derOctetString(pkcs1);
        int len = version.length + algorithm.length + octet.length;
        byte[] seq = new byte[1 + derLengthSize(len) + len];
        int offset = 0;
        seq[offset++] = 0x30;
        offset += writeDerLength(seq, offset, len);
        System.arraycopy(version, 0, seq, offset, version.length);
        offset += version.length;
        System.arraycopy(algorithm, 0, seq, offset, algorithm.length);
        offset += algorithm.length;
        System.arraycopy(octet, 0, seq, offset, octet.length);
        return seq;
    }

    static byte[] derOctetString(byte[] value) {
        byte[] out = new byte[1 + derLengthSize(value.length) + value.length];
        int offset = 0;
        out[offset++] = 0x04;
        offset += writeDerLength(out, offset, value.length);
        System.arraycopy(value, 0, out, offset, value.length);
        return out;
    }

    static int derLengthSize(int length) {
        if (length < 0x80) return 1;
        if (length < 0x100) return 2;
        if (length < 0x10000) return 3;
        return 4;
    }

    static int writeDerLength(byte[] out, int offset, int length) {
        if (length < 0x80) {
            out[offset] = (byte) length;
            return 1;
        }
        if (length < 0x100) {
            out[offset] = (byte) 0x81;
            out[offset + 1] = (byte) length;
            return 2;
        }
        if (length < 0x10000) {
            out[offset] = (byte) 0x82;
            out[offset + 1] = (byte) (length >> 8);
            out[offset + 2] = (byte) length;
            return 3;
        }
        out[offset] = (byte) 0x83;
        out[offset + 1] = (byte) (length >> 16);
        out[offset + 2] = (byte) (length >> 8);
        out[offset + 3] = (byte) length;
        return 4;
    }

    static String decode(String raw) {
        try {
            return URLDecoder.decode(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return raw;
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
