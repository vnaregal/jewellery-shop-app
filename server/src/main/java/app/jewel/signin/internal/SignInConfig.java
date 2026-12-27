package app.jewel.signin.internal;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SecretKeys.class, SignInLimits.class})
class SignInConfig {

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnBooleanProperty("jewel.cleaning.enabled")
    static class Schedules {
    }

    @Bean
    Secrets secrets(SecretKeys keys) {
        return new Secrets(keys);
    }
}
