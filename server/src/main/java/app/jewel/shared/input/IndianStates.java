package app.jewel.shared.input;

import java.util.regex.Pattern;

/** State codes used in GST numbers: 01 to 38, and 97 for other territory. */
public final class IndianStates {

    public static final Pattern CODE = Pattern.compile("0[1-9]|[12][0-9]|3[0-8]|97");

    private IndianStates() {
    }

    public static boolean isValid(String code) {
        return CODE.matcher(code).matches();
    }
}
