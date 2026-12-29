package io.framework.core.secret;

import java.util.Locale;
import java.util.Set;

/** 密钥中心协议稳定的领域编码。 */
public final class SecretCodes {
    private SecretCodes() {}

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DISABLED = "DISABLED";

    public static final String PROVIDER_MANAGED = "MANAGED";
    public static final String PROVIDER_ENV = "ENV";

    public static final String KIND_SECRET = "SECRET";
    public static final String KIND_CERTIFICATE = "CERTIFICATE";

    public static final Set<String> USAGE_TYPES =
        Set.of("INTEGRATION", "WEBHOOK", "JWT", "PAYMENT", "DEVICE", "OTHER");
    public static final Set<String> PROVIDERS = Set.of(PROVIDER_MANAGED, PROVIDER_ENV);

    public static String requireUsageType(String usageType) {
        if (usageType == null || usageType.isBlank())
            throw new IllegalArgumentException("usageType is required");
        String usage = usageType.trim().toUpperCase(Locale.ROOT);
        if (!USAGE_TYPES.contains(usage))
            throw new IllegalArgumentException("usageType is invalid");
        return usage;
    }

    public static String requireProvider(String provider) {
        if (provider == null || provider.isBlank())
            throw new IllegalArgumentException("provider is required");
        String value = provider.trim().toUpperCase(Locale.ROOT);
        if (!PROVIDERS.contains(value))
            throw new IllegalArgumentException("provider is invalid");
        return value;
    }
}
