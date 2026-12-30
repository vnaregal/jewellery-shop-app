package app.jewel.directory.internal;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A typed document number, such as 1001, ORD-1001, 12, 26-27/12 or INV/26-27/0012. {@code letters} and {@code year} are null
 * when they were not typed. {@code digits} has no leading zeros.
 */
record DocumentNumber(String letters, String year, String digits) {

    /**
     * Letters with a digit, such as the bill prefix A1, need a separator: A1007 is number 1007. A prefix of digits only, such as
     * 123, needs the year too, as it is printed on the bill.
     */
    private static final Pattern FORMAT = Pattern.compile(
            "(?:(?<any>[A-Z0-9]{1,3})(?:/(?=[0-9]{2}-[0-9]{2}/)|(?<=[A-Z][0-9]{0,2})[-/])|(?<only>[A-Z]{1,3}))?"
                    + "(?:(?<year>[0-9]{2}-[0-9]{2})/)?0*(?<digits>[0-9]{1,9})");

    /** A space can stand for a separator, as in A1 12. When that makes no number, it means nothing, as in 10 01. */
    static Optional<DocumentNumber> parse(String typed) {
        String text = typed.strip().toUpperCase(Locale.ROOT).replaceAll("\\s*([-/])\\s*", "$1");
        return read(text.replaceAll("\\s+", "/")).or(() -> read(text.replaceAll("\\s", "")));
    }

    private static Optional<DocumentNumber> read(String text) {
        Matcher m = FORMAT.matcher(text);
        return m.matches()
                ? Optional.of(new DocumentNumber(m.group("any") == null ? m.group("only") : m.group("any"), m.group("year"),
                        m.group("digits")))
                : Optional.empty();
    }
}
