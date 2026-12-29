package io.framework.auth.internal.oauth;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Registers DCR policy independently from whether the endpoint is enabled. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OAuthDynamicClientRegistrationProperties.class)
public class OAuthDynamicClientRegistrationConfiguration {}
