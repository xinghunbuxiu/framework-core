package io.framework.auth.internal;

/** Shared wire values for Framework-issued JWTs. */
public final class JwtConstants {
    public static final String ALGORITHM_HS256 = "HS256";
    public static final String TYPE_JWT = "JWT";
    public static final String TOKEN_USE_HUMAN_ACCESS = "human_access";
    public static final String TOKEN_USE_SERVICE_ACCESS = "service_access";
    public static final String TOKEN_USE_DELEGATED_HUMAN = "delegated_human";

    private JwtConstants() {}
}
