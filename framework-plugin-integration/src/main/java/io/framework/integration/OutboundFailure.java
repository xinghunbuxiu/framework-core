package io.framework.integration;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.Locale;
import java.util.regex.Pattern;

/** 出站失败稳定分类与脱敏（ADR-0152）。 */
final class OutboundFailure {
    private static final Pattern BEARER = Pattern.compile("(?i)bearer\\s+\\S+");
    private static final Pattern ABSOLUTE_URI =
            Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);

    enum Kind {
        TIMEOUT,
        NETWORK,
        DNS,
        INTERRUPTED,
        RATE_LIMITED,
        UPSTREAM_4XX,
        UPSTREAM_5XX,
        UPSTREAM_OTHER,
        INVOKE
    }

    private OutboundFailure() {}

    static Kind fromHttpStatus(int statusCode) {
        if (statusCode == 429) return Kind.RATE_LIMITED;
        if (statusCode >= 500 && statusCode <= 599) return Kind.UPSTREAM_5XX;
        if (statusCode >= 400 && statusCode <= 499) return Kind.UPSTREAM_4XX;
        if (statusCode < 200 || statusCode >= 300) return Kind.UPSTREAM_OTHER;
        throw new IllegalArgumentException("success status has no failure kind");
    }

    static Kind fromThrowable(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof InterruptedException) return Kind.INTERRUPTED;
            if (current instanceof HttpTimeoutException
                    || current instanceof HttpConnectTimeoutException) return Kind.TIMEOUT;
            if (current instanceof UnknownHostException) return Kind.DNS;
            if (current instanceof ConnectException) return Kind.NETWORK;
            current = current.getCause();
        }
        return Kind.INVOKE;
    }

    static String message(Kind kind, String detail) {
        String safe =
                redact(
                        detail == null || detail.isBlank()
                                ? kind.name().toLowerCase(Locale.ROOT)
                                : detail);
        return "http.rest[" + kind.name() + "]: " + safe;
    }

    static String redact(String text) {
        if (text == null || text.isBlank()) return "";
        String scrubbed = BEARER.matcher(text).replaceAll("Bearer ***");
        scrubbed = ABSOLUTE_URI.matcher(scrubbed).replaceAll("<redacted-uri>");
        return scrubbed.length() > 240 ? scrubbed.substring(0, 240) : scrubbed;
    }
}
