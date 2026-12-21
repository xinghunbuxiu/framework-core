package io.framework.core.secret;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SecretMaterialProperties.class)
class SecretMaterialConfiguration {
    @Bean
    SecretMaterialKeyRing secretMaterialKeyRing(SecretMaterialProperties properties) {
        return SecretMaterialKeyRing.from(properties);
    }
}
