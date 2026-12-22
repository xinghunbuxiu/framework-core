package io.framework.integration;

import java.time.Instant;

/**
 * Inbound webhook 时间戳重放窗口（ADR-0151）。
 */
final class WebhookTimestamp {
    private WebhookTimestamp() {}

    /**
     * @param timestampEpochSeconds 可选；HMAC 启用时若缺省则跳过时间窗（兼容旧客户端）
     * @param skewSeconds 允许偏差，默认由调用方传入（通常 300）
     */
    static void verifyOrThrow(String webhookHmacSecret, Long timestampEpochSeconds, int skewSeconds) {
        if (webhookHmacSecret == null || webhookHmacSecret.isBlank())
            return;
        if (timestampEpochSeconds == null)
            return;
        if (skewSeconds < 30 || skewSeconds > 3600)
            throw new IllegalArgumentException("webhook timestamp skew must be 30..3600");
        long now = Instant.now().getEpochSecond();
        long delta = Math.abs(now - timestampEpochSeconds);
        if (delta > skewSeconds)
            throw new IllegalArgumentException(
                "webhook timestamp outside replay window (±" + skewSeconds + "s)");
    }
}
