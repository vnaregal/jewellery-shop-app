package app.jewel.signin.internal;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(SecretKeys.class)
class SignInConfig {

    @Bean
    Secrets secrets(SecretKeys keys) {
        return new Secrets(keys);
    }
}
