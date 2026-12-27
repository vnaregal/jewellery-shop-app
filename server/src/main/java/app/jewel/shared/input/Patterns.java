package app.jewel.shared.input;

import java.util.regex.Pattern;

/** Forms that more than one record uses. */
public final class Patterns {

    public static final Pattern PAN = Pattern.compile("[A-Z]{5}[0-9]{4}[A-Z]");
    /** Loose on purpose: only sending a message proves an address. */
    public static final Pattern EMAIL = Pattern.compile("[^\\s@]{1,64}@[^\\s@]+\\.[^\\s@.]{2,}");
    /** A shop's own number may be a landline. */
    public static final Pattern PHONE = Pattern.compile("[0-9+(][0-9 ()+-]{4,24}");

    private Patterns() {
    }
}
