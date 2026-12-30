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

    static Optional<DocumentNumber> parse(String typed) {
        Matcher m = FORMAT.matcher(typed.replaceAll("\\s", "").toUpperCase(Locale.ROOT));
        return m.matches()
                ? Optional.of(new DocumentNumber(m.group("any") == null ? m.group("only") : m.group("any"), m.group("year"),
                        m.group("digits")))
                : Optional.empty();
    }
}
