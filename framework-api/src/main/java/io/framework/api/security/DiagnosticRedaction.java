package io.framework.api.security;

import java.util.regex.Pattern;

/** 诊断日志脱敏（ADR-0155/0157）：去掉 Bearer、绝对 URI、常见 prompt 字段原文。 */
public final class DiagnosticRedaction {
    private static final Pattern BEARER = Pattern.compile("(?i)bearer\\s+\\S+");
    private static final Pattern ABSOLUTE_URI =
            Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROMPT_FIELD =
            Pattern.compile(
                    "(?i)(\"(?:prompt|text|message|q|authorizationHeader|access_token|refresh_token)\"\\s*:\\s*\")([^\"]*)(\")");

    private DiagnosticRedaction() {}

    public static String redact(String text) {
        if (text == null || text.isBlank()) return "";
        String scrubbed = BEARER.matcher(text).replaceAll("Bearer ***");
        scrubbed = ABSOLUTE_URI.matcher(scrubbed).replaceAll("<redacted-uri>");
        scrubbed = PROMPT_FIELD.matcher(scrubbed).replaceAll("$1***$3");
        return scrubbed.length() > 400 ? scrubbed.substring(0, 400) : scrubbed;
    }
}
