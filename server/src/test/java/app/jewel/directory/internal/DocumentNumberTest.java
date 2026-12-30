package app.jewel.directory.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DocumentNumberTest {

    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "1001, -, -, 1001", "ORD-1001, ORD, -, 1001", "ord 1001, ORD, -, 1001", "ORD1001, ORD, -, 1001",
            "12, -, -, 12", "0012, -, -, 12", "26-27/12, -, 26-27, 12", "INV/26-27/0012, INV, 26-27, 12",
            "' inv / 26-27 / 12 ', INV, 26-27, 12", "INV26-27/12, INV, 26-27, 12", "A1/26-27/7, A1, 26-27, 7",
            "1A2/26-27/7, 1A2, 26-27, 7", "123/26-27/0012, 123, 26-27, 12", "A1007, A, -, 1007", "a1 12, A1, -, 12", "' a1  0012 ', A1, -, 12",
            "INV 26-27 12, INV, 26-27, 12", "A1 / 26-27 / 7, A1, 26-27, 7", "10 01, -, -, 1001", "ord - 1001, ORD, -, 1001",
            "12345, -, -, 12345", "0, -, -, 0"})
    void understood(String typed, String letters, String year, String digits) {
        assertThat(DocumentNumber.parse(typed)).contains(new DocumentNumber(letters, year, digits));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "Kavitha", "/", "26-27", "12/", "/12/", "ORD", "೧೨", "%", "_", "9812345670", "INVO-12",
            "26-27/", "1/2/3", "123/12", "12a"})
    void notANumber(String typed) {
        assertThat(DocumentNumber.parse(typed)).isEmpty();
    }

    @org.junit.jupiter.api.Test
    void veryLong() {
        assertThat(DocumentNumber.parse("9".repeat(100))).isEmpty();
        assertThat(DocumentNumber.parse("0".repeat(99) + "7")).contains(new DocumentNumber(null, null, "7"));
    }
}
