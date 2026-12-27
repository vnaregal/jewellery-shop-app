package app.jewel.shared.input;

import app.jewel.shared.error.ApiException;

/** Text a person typed. */
public final class Text {

    private Text() {
    }

    /** False for control characters and broken characters, which PostgreSQL refuses or nobody can read. */
    static boolean isStorable(String text, boolean lineBreaks) {
        return text.codePoints().noneMatch(c -> Character.isISOControl(c) && !(lineBreaks && c == '\n')
                || c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE);
    }

    /** What to search for, from the address of a call. Null when there is nothing to search for. */
    public static String search(String parameter, String typed) {
        String text = typed == null ? "" : typed.strip();
        if (text.length() > 100 || !isStorable(text, false)) {
            throw ApiException.invalidField(parameter);
        }
        return text.isEmpty() ? null : text;
    }

    /** For {@code LIKE :x ESCAPE '\'}: finds the text anywhere, with its own % and _ taken as they are. */
    public static String anywhere(String text) {
        return "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
