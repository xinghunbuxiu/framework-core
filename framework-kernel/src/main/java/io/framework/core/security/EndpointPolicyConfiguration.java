package io.framework.core.security;

import io.framework.api.security.FrameworkEndpointPolicy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class EndpointPolicyConfiguration {
    @Bean
    FrameworkEndpointPolicy frameworkEndpointPolicy(
            @Value(
                            "${framework.security.allow-private-http:${framework.auth.allow-private-http:false}}")
                    boolean allowPrivateHttp) {
        return new FrameworkEndpointPolicy(allowPrivateHttp);
    }
}
