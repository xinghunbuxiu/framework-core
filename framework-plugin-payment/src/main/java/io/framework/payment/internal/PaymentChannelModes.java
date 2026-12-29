package io.framework.payment.internal;

import java.util.Locale;
import java.util.Set;

/**
 * 支付渠道完成/执行模式（ADR-0072/0086/0087/0088/0089）。
 */
public final class PaymentChannelModes {
    public static final String LOCAL = "local";
    public static final String NOTIFY = "notify";
    /** Framework 执行预下单与回调验签。 */
    public static final String CHANNEL = "channel";

    private static final Set<String> MODES = Set.of(LOCAL, NOTIFY, CHANNEL);

    private PaymentChannelModes() {}

    public static String require(String mode) {
        if (mode == null || mode.isBlank())
            return LOCAL;
        String value = mode.trim().toLowerCase(Locale.ROOT);
        if (!MODES.contains(value))
            throw new IllegalArgumentException(
                "framework.payment.channel.mode must be local|notify|channel; got=" + mode);
        return value;
    }

    /** 仅 LOCAL 由 runner 自动 charge/refund 完成。 */
    public static boolean autoCompletes(String mode) {
        return LOCAL.equals(require(mode));
    }

    public static boolean executesChannel(String mode) {
        return CHANNEL.equals(require(mode));
    }
}
