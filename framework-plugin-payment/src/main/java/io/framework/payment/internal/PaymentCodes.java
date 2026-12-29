package io.framework.payment.internal;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;
import java.util.Set;

/** 收款账户协议稳定编码。 */
public final class PaymentCodes {
    /** Core {@code fw_node_relation} type for payment USES materialization (ADR-0057). */
    public static final String RELATION_USES = "USES";

    public static final String CHANNEL_WECHAT = "WECHAT";
    public static final String CHANNEL_ALIPAY = "ALIPAY";
    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    public static final String ORDER_ACCEPTED = "ACCEPTED";
    public static final String ORDER_COMPLETED = "COMPLETED";
    public static final String ORDER_FAILED = "FAILED";

    public static final String REFUND_ACCEPTED = "ACCEPTED";
    public static final String REFUND_COMPLETED = "COMPLETED";
    public static final String REFUND_FAILED = "FAILED";

    public static final Set<String> CHANNELS =
        Set.of(CHANNEL_WECHAT, CHANNEL_ALIPAY);

    private PaymentCodes() {}

    public static String requireChannel(String channel) {
        if (channel == null || channel.isBlank())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "channel is required");
        String value = channel.trim().toUpperCase(Locale.ROOT);
        if (!CHANNELS.contains(value))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "channel is invalid");
        return value;
    }
}
