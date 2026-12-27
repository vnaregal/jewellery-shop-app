package app.jewel.shared.input;

import java.util.UUID;
import java.util.regex.Pattern;

final class Ids {

    private static final Pattern FULL =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private Ids() {
    }

    /** Null when it is not a full UUID. Java itself also accepts short ones such as 1-1-1-1-1. */
    static UUID parse(String text) {
        return text != null && FULL.matcher(text).matches() ? UUID.fromString(text) : null;
    }
}
