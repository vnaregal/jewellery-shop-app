package app.jewel.shared.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class DevSecretsCheckTest {

    /** The real development settings, with or without the dev profile. */
    private static MockEnvironment devSettings(String profile) throws Exception {
        MockEnvironment env = new MockEnvironment();
        new YamlPropertySourceLoader().load("dev", new ClassPathResource("application-dev.yaml"))
                .forEach(env.getPropertySources()::addLast);
        env.setActiveProfiles(profile);
        return env;
    }

    @ParameterizedTest
    @CsvSource({"spring.datasource.password", "spring.flyway.password", "jewel.keys.otp.values.1", "jewel.keys.pin.values.1"})
    void aDevelopmentSecretIsRefusedElsewhere(String setting) throws Exception {
        String value = devSettings("dev").getProperty(setting);
        MockEnvironment real = new MockEnvironment().withProperty(setting, value);
        assertThatThrownBy(() -> new DevSecretsCheck(real)).hasMessageContaining(setting).hasMessageNotContaining(value);
    }

    @Test
    void theDevProfileMayUseThem() {
        assertThatCode(() -> new DevSecretsCheck(devSettings("dev"))).doesNotThrowAnyException();
    }

    @Test
    void otherSecretsPass() {
        MockEnvironment real = new MockEnvironment().withProperty("spring.datasource.password", "a real one");
        assertThatCode(() -> new DevSecretsCheck(real)).doesNotThrowAnyException();
    }
}
