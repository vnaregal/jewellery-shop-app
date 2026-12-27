package app.jewel.shared.input;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.jewel.shared.error.ApiException;
import app.jewel.shared.input.Fields.Need;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class FieldsTest {

    enum Colour { RED, BLUE }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static Fields of(String json) {
        return Fields.of(JSON.readTree(json));
    }

    private static Map<String, String> refused(String json, Consumer<Fields> read) {
        Fields f = of(json);
        read.accept(f);
        try {
            f.check();
        } catch (ApiException e) {
            assertThat(e.status()).isEqualTo(400);
            assertThat(e.code()).isEqualTo("FIELD_INVALID");
            return e.fields();
        }
        return Map.of();
    }

    @Test
    void aFieldNotSentKeepsItsValue() {
        Fields f = of("{}");
        assertThat(f.text("name", "Old", 20, Need.REQUIRED)).isEqualTo("Old");
        assertThat(f.text("email", null, 20, Need.OPTIONAL)).isNull();
        assertThat(f.decimal("rate", BigDecimal.TEN, 5, 2, Need.REQUIRED)).isEqualByComparingTo("10");
        assertThat(f.integer("days", 3, 0, 9)).isEqualTo(3);
        assertThat(f.flag("active", true)).isTrue();
        assertThat(f.choice("colour", Colour.RED, Colour.class)).isEqualTo(Colour.RED);
        assertThat(f.lines("terms", List.of("a"), 5, 10)).containsExactly("a");
        assertThat(f.sent("name")).isFalse();
        f.check();
    }

    @Test
    void nullOrBlankClearsOnlyAnOptionalField() {
        for (String empty : List.of("null", "\"\"", "\"  \"")) {
            Fields f = of("{\"email\":" + empty + "}");
            assertThat(f.text("email", "a@b", 20, Need.OPTIONAL)).isNull();
            f.check();
            assertThat(refused("{\"name\":" + empty + "}", g -> g.text("name", "Old", 20, Need.REQUIRED)))
                    .isEqualTo(Map.of("name", "REQUIRED"));
        }
        assertThat(refused("{\"n\":null,\"b\":null,\"d\":null,\"i\":null,\"c\":null,\"l\":null}", f -> {
            f.integer("n", 1, 0, 9);
            f.flag("b", true);
            f.date("d", LocalDate.EPOCH);
            f.id("i", null);
            f.choice("c", Colour.RED, Colour.class);
            f.lines("l", List.of(), 5, 10);
        })).hasSize(6).containsEntry("n", "REQUIRED").doesNotContainValue("INVALID");
    }

    @Test
    void everyBadFieldIsNamed() {
        assertThat(refused("{\"colour\":\"GREEN\",\"day\":\"2026-02-30\"}", f -> {
            f.choice("colour", null, Colour.class);
            f.date("day", null);
            f.text("name", null, 5, Need.REQUIRED);
            f.version();
        })).isEqualTo(Map.of("colour", "INVALID", "day", "INVALID", "name", "REQUIRED", "version", "REQUIRED"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"10,300\"", "\"1e5\"", "\"೧೦೩೦೦\"", "\"-1\"", "\"+1\"", "\"1.234\"", "\".5\"", "\"5.\"",
            "\"123456\"", "10300", "true", "[]"})
    void aNumberThatIsNotPlainIsRefused(String typed) {
        assertThat(refused("{\"rate\":" + typed + "}", f -> f.decimal("rate", null, 5, 2, Need.REQUIRED)))
                .isEqualTo(Map.of("rate", "INVALID"));
    }

    @Test
    void plainNumbersAreRead() {
        Fields f = of("{\"a\":\"10300\",\"b\":\" 10300.5 \",\"c\":\"0\"}");
        assertThat(f.decimal("a", null, 5, 2, Need.REQUIRED)).isEqualTo(new BigDecimal("10300.00"));
        assertThat(f.decimal("b", null, 5, 2, Need.REQUIRED)).isEqualTo(new BigDecimal("10300.50"));
        assertThat(f.decimal("c", null, 5, 2, Need.REQUIRED)).isEqualTo(new BigDecimal("0.00"));
        f.check();
    }

    @Test
    void textRules() {
        assertThat(refused("{\"a\":\"123456\",\"b\":\"x\\u0000y\",\"c\":\"x\\ny\",\"d\":\"\\ud800\",\"e\":5}", f -> {
            for (String name : List.of("a", "b", "c", "d", "e")) {
                f.text(name, null, 5, Need.REQUIRED);
            }
        })).hasSize(5).doesNotContainValue("REQUIRED");
        assertThat(refused("{\"a\":\"x\\ty\"}", f -> f.address("a", null, 50, Need.REQUIRED))).hasSize(1);
        Fields f = of("{\"a\":\" Market Road\\r\\nHubballi \",\"k\":\" ಕ್\\u200dಷ \",\"p\":\"12\"}");
        assertThat(f.address("a", null, 50, Need.REQUIRED)).isEqualTo("Market Road\nHubballi");
        assertThat(f.text("k", null, 10, Need.REQUIRED)).isEqualTo("ಕ್\u200dಷ");
        assertThat(f.matching("p", null, Pattern.compile("[0-9]{2}"), Need.REQUIRED)).isEqualTo("12");
        f.check();
    }

    @Test
    void otherKinds() {
        assertThat(refused("{\"n\":10,\"b\":\"true\",\"i\":\"x\",\"l\":[\"a\",\"b\",\"c\"],\"m\":\"12\",\"v\":1.5}", f -> {
            f.integer("n", null, 0, 9);
            f.flag("b", null);
            f.id("i", null);
            f.lines("l", null, 2, 10);
            f.mobile("m", null, Need.REQUIRED);
            f.integer("v", null, 0, 9);
        })).hasSize(6).doesNotContainValue("REQUIRED");
        Fields f = of("{\"m\":\"098765 43210\",\"l\":[\" a \",\"b\"],\"version\":4}");
        assertThat(f.mobile("m", null, Need.REQUIRED)).isEqualTo("+919876543210");
        assertThat(f.lines("l", null, 2, 10)).containsExactly("a", "b");
        assertThat(f.version()).isEqualTo(4);
        f.check();
    }

    @Test
    void aFieldThatMayNotBeSent() {
        assertThat(refused("{\"code\":\"22K\"}", f -> f.refuse("code"))).isEqualTo(Map.of("code", "INVALID"));
        assertThat(refused("{}", f -> f.refuse("code"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "null", "\"x\"", "5"})
    void theBodyIsAnObject(String body) {
        assertThatThrownBy(() -> of(body)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code()).isEqualTo("FIELD_INVALID"));
    }
}
