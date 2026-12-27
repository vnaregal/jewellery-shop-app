package app.jewel.signin.internal;

/** Four-digit PINs that are too easy to guess. */
public final class PinRules {

    private PinRules() {
    }

    /** Four equal digits, a run up or down by one, or a repeated pair such as 1212. */
    public static boolean isEasy(String pin) {
        int step = pin.charAt(1) - pin.charAt(0);
        boolean evenSteps = pin.charAt(2) - pin.charAt(1) == step && pin.charAt(3) - pin.charAt(2) == step;
        boolean equalOrRun = evenSteps && Math.abs(step) <= 1;
        boolean repeatedPair = pin.substring(0, 2).equals(pin.substring(2));
        return equalOrRun || repeatedPair;
    }
}
