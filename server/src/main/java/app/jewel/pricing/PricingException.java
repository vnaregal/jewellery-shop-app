package app.jewel.pricing;

/** A calculation was refused. {@code code} is the API error code, e.g. WEIGHT_INVALID. */
public final class PricingException extends RuntimeException {

    private final String code;

    public PricingException(String code) {
        super(code);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
