package io.framework.auth.internal.oauth;

/** Protocol-stable OAuth domain codes used by Auth Node persistence. */
public final class OAuthCodes {
    private OAuthCodes() {}

    public static final String GRANT_AUTHORIZATION_CODE = "authorization_code";
    public static final String GRANT_REFRESH_TOKEN = "refresh_token";
    public static final String RESPONSE_CODE = "code";
    public static final String PKCE_S256 = "S256";
    public static final String AUTH_METHOD_NONE = "none";
    public static final String AUTH_METHOD_CLIENT_SECRET_BASIC = "client_secret_basic";
    public static final String TOKEN_TYPE_BEARER = "Bearer";
    public static final String URI_SCHEME_HTTP = "http";
    public static final String URI_SCHEME_HTTPS = "https";
}
