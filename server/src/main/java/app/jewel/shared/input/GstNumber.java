package app.jewel.shared.input;

import app.jewel.shared.error.ApiException;
import java.util.Locale;
import java.util.regex.Pattern;

/** A GST number: state code, PAN, entity number, Z and a check character (FR-SHP-08). */
public record GstNumber(String value) {

    private static final Pattern FORMAT = Pattern.compile("[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]");
    private static final String SYMBOLS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    public static GstNumber parse(String typed) {
        String value = typed.strip().toUpperCase(Locale.ROOT);
        if (!FORMAT.matcher(value).matches()) {
            throw new ApiException(400, "GSTIN_FORMAT");
        }
        return new GstNumber(value);
    }

    public String stateCode() {
        return value.substring(0, 2);
    }

    public String pan() {
        return value.substring(2, 12);
    }

    public boolean checkCharacterRight() {
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int product = SYMBOLS.indexOf(value.charAt(i)) * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return SYMBOLS.charAt((36 - sum % 36) % 36) == value.charAt(14);
    }

    /** For records that may not hold a PAN. */
    public String masked() {
        return stateCode() + "…" + value.substring(12);
    }

    /** Holds a PAN, so it must not reach a log by accident. */
    @Override
    public String toString() {
        return masked();
    }
}
