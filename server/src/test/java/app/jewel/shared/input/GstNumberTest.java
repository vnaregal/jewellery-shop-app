package app.jewel.shared.input;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GstNumberTest {

    @Test
    void rightNumber() {
        GstNumber n = GstNumber.parse(" 27aapfu0939f1zv ");
        assertThat(n.value()).isEqualTo("27AAPFU0939F1ZV");
        assertThat(n.stateCode()).isEqualTo("27");
        assertThat(n.pan()).isEqualTo("AAPFU0939F");
        assertThat(n.checkCharacterRight()).isTrue();
        assertThat(n.masked()).isEqualTo("27…1ZV");
    }

    @Test
    void wrongCheckCharacterIsNoticed() {
        assertThat(GstNumber.parse("27AAPFU0939F1ZA").checkCharacterRight()).isFalse();
        // Two digits swapped, the usual typing mistake.
        assertThat(GstNumber.parse("27AAPFU9039F1ZV").checkCharacterRight()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"27AAPFU0939F1Z", "27AAPFU0939F1YV", "AAAAPFU0939F1ZV", "27AAPFU0939F1ZVV", "27AAPFU0939F0ZV"})
    void wrongFormat(String typed) {
        assertThatThrownBy(() -> GstNumber.parse(typed)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(400);
            assertThat(e.code()).isEqualTo("GSTIN_FORMAT");
        });
    }

    @Test
    void stateCodes() {
        for (String good : new String[] {"01", "29", "38", "97"}) {
            assertThat(IndianStates.isValid(good)).as(good).isTrue();
        }
        for (String bad : new String[] {"00", "39", "98", "9", "2a", "029"}) {
            assertThat(IndianStates.isValid(bad)).as(bad).isFalse();
        }
    }
}
