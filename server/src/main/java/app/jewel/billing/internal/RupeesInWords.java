package app.jewel.billing.internal;

import java.math.BigDecimal;

/** Whole rupees in words, with lakh and crore (FR-INV-16). */
public final class RupeesInWords {

    private static final String[] SMALL = {"", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"};

    private RupeesInWords() {
    }

    public static String of(BigDecimal rupees) {
        long whole = rupees.longValueExact();
        String words = whole == 0 ? "zero" : words(whole).strip();
        return Character.toUpperCase(words.charAt(0)) + words.substring(1) + " only";
    }

    /** Each part starts with a space. Nothing for 0. */
    private static String words(long n) {
        if (n >= 10_000_000) {
            return words(n / 10_000_000) + " crore" + words(n % 10_000_000);
        }
        if (n >= 100_000) {
            return words(n / 100_000) + " lakh" + words(n % 100_000);
        }
        if (n >= 1000) {
            return words(n / 1000) + " thousand" + words(n % 1000);
        }
        if (n >= 100) {
            return words(n / 100) + " hundred" + words(n % 100);
        }
        if (n >= 20) {
            return " " + TENS[(int) (n / 10)] + words(n % 10);
        }
        return n == 0 ? "" : " " + SMALL[(int) n];
    }
}
