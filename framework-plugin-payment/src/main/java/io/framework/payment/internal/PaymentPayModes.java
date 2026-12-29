package io.framework.payment.internal;

import java.util.Locale;
import java.util.Set;

/** channel 预下单调起模式（ADR-0087/0092/0097）。 */
public final class PaymentPayModes {
    public static final String JSAPI = "JSAPI";
    public static final String QR = "QR";
    public static final String H5 = "H5";
    public static final String APP = "APP";

    private static final Set<String> MODES = Set.of(JSAPI, QR, H5, APP);

    private PaymentPayModes() {}

    public static String require(String payMode) {
        if (payMode == null || payMode.isBlank())
            return JSAPI;
        String value = payMode.trim().toUpperCase(Locale.ROOT);
        if (!MODES.contains(value))
            throw new IllegalArgumentException("payMode must be JSAPI|QR|H5|APP; got=" + payMode);
        return value;
    }

    public static boolean isQr(String payMode) {
        return QR.equals(require(payMode));
    }

    public static boolean isH5(String payMode) {
        return H5.equals(require(payMode));
    }

    public static boolean isApp(String payMode) {
        return APP.equals(require(payMode));
    }
}
