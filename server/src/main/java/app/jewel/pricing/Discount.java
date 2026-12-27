package app.jewel.pricing;

import java.math.BigDecimal;

public record Discount(Kind kind, BigDecimal value) {

    public enum Kind { NONE, AMOUNT, PERCENT }

    public static Discount none() {
        return new Discount(Kind.NONE, BigDecimal.ZERO);
    }
}
