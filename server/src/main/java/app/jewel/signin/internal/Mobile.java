package app.jewel.signin.internal;

import app.jewel.shared.error.ApiException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Indian mobile numbers. However it is typed, one person has one stored form: {@code +91} and ten digits. */
public final class Mobile {

    private static final Pattern TYPED = Pattern.compile("(?:\\+?91|0)?([6-9][0-9]{9})");

    private Mobile() {
    }

    public static String normalise(String typed) {
        Matcher m = TYPED.matcher(typed == null ? "" : typed.replaceAll("[ -]", ""));
        if (!m.matches()) {
            throw ApiException.invalidField("mobile");
        }
        return "+91" + m.group(1);
    }
}
