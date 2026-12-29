package app.jewel.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The Indian system, with lakh and crore (FR-INV-16). */
class RupeesInWordsTest {

    @ParameterizedTest
    @CsvSource({
            "0.00, Zero only",
            "1.00, One only",
            "19.00, Nineteen only",
            "20.00, Twenty only",
            "42.00, Forty two only",
            "100.00, One hundred only",
            "1001.00, One thousand one only",
            "100000.00, One lakh only",
            "123534.00, One lakh twenty three thousand five hundred thirty four only",
            "10000000.00, One crore only",
            "999999999999.00, Ninety nine thousand nine hundred ninety nine crore ninety nine lakh ninety nine thousand "
                    + "nine hundred ninety nine only"})
    void inWords(BigDecimal rupees, String words) {
        assertThat(RupeesInWords.of(rupees)).isEqualTo(words);
    }
}
