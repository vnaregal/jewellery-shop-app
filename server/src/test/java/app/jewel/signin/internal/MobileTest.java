package app.jewel.signin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class MobileTest {

    @ParameterizedTest
    @ValueSource(strings = {"9876543210", "+919876543210", "919876543210", "09876543210", "+91 98765 43210",
        "98765-43210"})
    void oneStoredForm(String typed) {
        assertThat(Mobile.normalise(typed)).isEqualTo("+919876543210");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"12345", "5876543210", "+14155550100", "98765432101", "98765abc10", "९८७६५४३२१०"})
    void refused(String typed) {
        assertThatThrownBy(() -> Mobile.normalise(typed)).isInstanceOfSatisfying(ApiException.class, e -> {
            assertThat(e.status()).isEqualTo(400);
            assertThat(e.code()).isEqualTo("FIELD_INVALID");
            assertThat(e.fields()).containsOnlyKeys("mobile");
        });
    }
}
