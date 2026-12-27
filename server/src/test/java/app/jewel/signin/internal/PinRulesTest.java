package app.jewel.signin.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PinRulesTest {

    @ParameterizedTest
    @ValueSource(strings = {"1111", "0000", "1234", "4321", "0123", "9876", "1212", "9090"})
    void easy(String pin) {
        assertThat(PinRules.isEasy(pin)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1357", "2580", "1122", "1221", "8901"})
    void notEasy(String pin) {
        assertThat(PinRules.isEasy(pin)).isFalse();
    }
}
